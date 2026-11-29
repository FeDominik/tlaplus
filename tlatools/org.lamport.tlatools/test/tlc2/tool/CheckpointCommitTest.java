package tlc2.tool;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.TreeMap;
import java.util.function.IntConsumer;

import org.junit.After;
import org.junit.Test;

import tlc2.TLC;
import tlc2.TLCGlobals;
import tlc2.TestMPRecorder;
import tlc2.output.EC;
import tlc2.output.MP;
import tlc2.tool.liveness.LiveWorker;
import tlc2.tool.queue.DiskStateQueue;
import tlc2.util.FP64;
import tlc2.value.RandomEnumerableValues;
import tlc2.value.ValueInputStream;
import util.FileUtil;
import util.InternTable;
import util.ToolIO;
import util.UniqueString;

/**
 * The commits of the parts of a checkpoint are one commit: a kill at any
 * instant of {@link ModelChecker#checkpoint()} leaves either the whole
 * checkpoint before or, from the marker on, the whole new one (see
 * {@link ModelChecker#CHKPT_COMMIT_MARKER}).
 * <p>
 * The test lets a run write checkpoint A and, some levels later, checkpoint B
 * over it, and copies the checkpoint directory at every step of the commit of
 * B. A copy is what a kill at that step leaves. The test recovers from every
 * copy, and from copies in which the commit of a part or the deletion of the
 * queue's pool files is cut in the middle. Each recovery has to take up
 * checkpoint B (A before the marker) and has to end as a run that was never
 * cut: with all states found and the liveness property violated. The violation
 * lies in the states behind both checkpoints, so a recovery that reads the
 * queue of B beside the liveness graph of A misses it.
 */
public class CheckpointCommitTest extends CommonTestCase {

	static {
		// Read by ModelChecker when that class is initialized. Set it before any
		// active use so that runs keep the checkpoint directory.
		System.setProperty(ModelChecker.class.getName() + ".vetoCleanup", "true");
		// Read by DiskStateQueue when that class is initialized: with two states
		// per pool file, the queue of the spec's eight states per level has pool
		// files, and the commit of a checkpoint has files of the checkpoint
		// before to delete.
		System.setProperty(DiskStateQueue.class.getName() + ".BufSize", "2");
	}

	private static final String SPEC = "CheckpointCommit";
	/**
	 * With this config a state of the first hundred levels costs milliseconds,
	 * which is the time the test has to take its checkpoints.
	 */
	private static final String SLOW = "CheckpointCommitSlow";
	/** The states of twelve and of fifty levels, of the hundred slow ones. */
	private static final long STATES_A = 100L;
	private static final long STATES_B = 400L;
	private static final long SEED = 42L;
	private static final int FP = 2;
	/** A checkpoint interval so long that TLC writes no checkpoint by itself. */
	private static final int CHECKPOINT_MINUTES = Integer.MAX_VALUE / 60000;
	private static final long TIMEOUT = 120000L;

	/* The steps of ModelChecker#checkpoint (see ModelChecker#checkpointObserver). */
	private static final int BEGUN = 0;
	private static final int MARKER = 1;
	private static final int QUEUE = 2;
	private static final int FPSET = 4;
	private static final int INTERN = 5;
	private static final int DELETED = 8;

	private final long savedSeed = RandomEnumerableValues.getSeed();
	private final long savedPoly = FP64.getIrredPoly();
	private final int savedWorkers = TLCGlobals.getNumWorkers();
	private final long savedChkpt = TLCGlobals.chkptDuration;
	private final String savedMetaDir = TLCGlobals.metaDir;
	private final String savedLnCheck = TLCGlobals.lnCheck;
	private final String savedUserDir = ToolIO.getUserDir();
	private File root;
	private int copySeq;

	@After
	public void restoreGlobals() {
		ModelChecker.checkpointObserver = null;
		RandomEnumerableValues.setSeed(savedSeed);
		FP64.Init(savedPoly);
		TLCGlobals.setNumWorkers(savedWorkers);
		TLCGlobals.chkptDuration = savedChkpt;
		TLCGlobals.metaDir = savedMetaDir;
		TLCGlobals.lnCheck = savedLnCheck;
		ToolIO.setUserDir(savedUserDir);
		resetStatics();
		if (root != null) {
			FileUtil.deleteDir(root, true);
		}
	}

	@Test
	public void testKillAtEveryStepOfTheCommit() throws Exception {
		root = Files.createTempDirectory("tlc-checkpoint-commit").toFile();

		// The run that is never cut.
		final Run uncut = run(SPEC, new File(root, "uncut"), null);
		assertTrue(uncut.recorder.recordedWithStringValue(EC.TLC_TEMPORAL_PROPERTY_VIOLATED, "Prop"));
		assertEquals("0", stats(uncut)[2]);

		// The run that writes checkpoint A and then checkpoint B over it.
		TLCGlobals.mainChecker = null;
		final Run[] written = new Run[1];
		final Throwable[] failure = new Throwable[1];
		final Thread runner = new Thread(new Runnable() {
			public void run() {
				try {
					written[0] = CheckpointCommitTest.this.run(SLOW, new File(root, "create"), null);
				} catch (Throwable e) {
					failure[0] = e;
				}
			}
		}, "checkpoint-commit");
		runner.start();
		final TreeMap<Integer, File> cuts = new TreeMap<Integer, File>();
		final File whole;
		try {
			final ModelChecker checker = awaitChecker(runner);
			final File dir = new File(checker.metadir);
			// Checkpoint A, and a copy of it.
			final TreeMap<Integer, File> first = checkpoint(checker, runner, STATES_A, dir, "A", DELETED);
			assertEquals(1, first.size());
			whole = first.get(DELETED);
			// Checkpoint B, and a copy of the directory at every step of its commit.
			cuts.putAll(checkpoint(checker, runner, STATES_B, dir, "cut", BEGUN));
		} finally {
			ModelChecker.checkpointObserver = null;
			runner.join(TIMEOUT);
		}
		assertFalse(runner.isAlive());
		assertNull(failure[0]);
		// Neither the checkpoints nor the copying changes what the run finds.
		assertTrue(written[0].recorder.recordedWithStringValue(EC.TLC_TEMPORAL_PROPERTY_VIOLATED, "Prop"));
		assertEquals(uncut.errorCode, written[0].errorCode);
		assertEquals(stats(uncut)[1], stats(written[0])[1]);
		assertEquals(2, written[0].recorder.getRecords(EC.TLC_CHECKPOINT_END).size());
		assertEquals(Arrays.asList(0, 1, 2, 3, 4, 5, 6, 7, 8), new ArrayList<Integer>(cuts.keySet()));

		// What a recovery from each of the two whole checkpoints reports.
		assertWhole(whole);
		final String[] countsA = recovered(recover(copy(whole, "wholeA")), uncut);
		assertWhole(cuts.get(DELETED));
		final String[] countsB = recovered(recover(copy(cuts.get(DELETED), "wholeB")), uncut);
		assertTrue(Long.parseLong(countsA[0]) < Long.parseLong(countsB[0]));

		// A kill before the marker leaves checkpoint A, and the new files of B
		// beside it, which a recovery does not touch.
		final File begun = cuts.get(BEGUN);
		assertFalse(marker(begun).exists());
		assertTrue(new File(begun, "queue.tmp").isFile());
		assertTrue(new File(begun, "dgraph_0.chkpt.tmp").isFile());
		final File copyOfBegun = copy(begun, "begun");
		assertArrayEquals(countsA, recovered(recover(copyOfBegun), uncut));
		assertTrue(new File(copyOfBegun, "queue.tmp").isFile());
		assertTrue(new File(copyOfBegun, "dgraph_0.chkpt.tmp").isFile());

		// A kill from the marker on leaves checkpoint B, whatever has committed.
		for (int step = MARKER; step <= DELETED; step++) {
			final File cut = cuts.get(step);
			assertEquals("step " + step, step < DELETED, marker(cut).exists());
			final File copy = copy(cut, "step" + step);
			assertArrayEquals("step " + step, countsB, recovered(recover(copy), uncut));
			assertWhole(copy);
		}

		// A kill inside the commit of a part: its committed file is deleted and
		// its new file is not renamed yet. The copy is the one of the step before
		// the part's commit.
		assertCutInside(cuts.get(MARKER), "queue.chkpt", "queue.tmp", countsB, uncut);
		assertCutInside(cuts.get(QUEUE), SPEC + "-0.chkpt", SPEC + "-0.tmp", countsB, uncut);
		assertCutInside(cuts.get(FPSET), "vars.chkpt", "vars.tmp", countsB, uncut);
		assertCutInside(cuts.get(INTERN), "dgraph_0.chkpt", "dgraph_0.chkpt.tmp", countsB, uncut);

		// A kill inside the commit of the queue, which first deletes the pool
		// files that only checkpoint A needs: some are deleted, or all, with
		// queue.chkpt still the one of A, or all and queue.chkpt as well.
		final File beforeQueue = cuts.get(MARKER);
		final int lowest = lowestPoolFile(new File(beforeQueue, "queue.tmp"));
		final List<File> obsolete = poolFilesBelow(beforeQueue, lowest);
		assertTrue("The commit of the queue has to delete several pool files, not " + obsolete.size() + ".",
				obsolete.size() >= 2);
		assertTrue(poolFilesBelow(cuts.get(QUEUE), lowest).isEmpty());
		assertTrue(new File(cuts.get(QUEUE), Integer.toString(lowest)).isFile());
		for (int variant = 0; variant < 3; variant++) {
			final File copy = copy(beforeQueue, "pool");
			final List<File> files = poolFilesBelow(copy, lowest);
			for (final File file : variant == 0 ? files.subList(0, files.size() / 2) : files) {
				assertTrue(file.delete());
			}
			if (variant == 2) {
				assertTrue(new File(copy, "queue.chkpt").delete());
			}
			assertArrayEquals("variant " + variant, countsB, recovered(recover(copy), uncut));
			assertWhole(copy);
			assertTrue(poolFilesBelow(copy, lowest).isEmpty());
		}
	}

	private static ModelChecker awaitChecker(Thread runner) throws InterruptedException {
		final long deadline = System.currentTimeMillis() + TIMEOUT;
		while (!(TLCGlobals.mainChecker instanceof ModelChecker)) {
			assertTrue("TLC has not started to check the model.",
					runner.isAlive() && System.currentTimeMillis() < deadline);
			Thread.sleep(1L);
		}
		return (ModelChecker) TLCGlobals.mainChecker;
	}

	/**
	 * Has the given model checker write a checkpoint once it has found the given
	 * number of states, as its periodic work does: with the workers suspended.
	 * It keeps them suspended during the commit, so that the copies it takes of
	 * the directory, from the given step of the commit on, each hold the files
	 * of one instant.
	 *
	 * @return the copies by the step of the commit
	 */
	private TreeMap<Integer, File> checkpoint(final ModelChecker checker, Thread runner, long states,
			final File dir, final String name, final int from) throws Exception {
		final long deadline = System.currentTimeMillis() + TIMEOUT;
		while (checker.theFPSet.size() < states) {
			assertTrue("TLC has ended before the test took its checkpoint.",
					runner.isAlive() && System.currentTimeMillis() < deadline);
			Thread.sleep(1L);
		}
		final TreeMap<Integer, File> copies = new TreeMap<Integer, File>();
		ModelChecker.checkpointObserver = new IntConsumer() {
			public void accept(int step) {
				if (step == BEGUN) {
					// checkpoint() has resumed the workers.
					assertTrue(checker.theStateQueue.suspendAll());
				}
				if (step >= from) {
					final File copy = new File(root, name + "-" + step);
					try {
						copyDir(dir, copy);
					} catch (IOException e) {
						throw new UncheckedIOException(e);
					}
					assertNull(copies.put(step, copy));
				}
			}
		};
		try {
			assertTrue("TLC has ended before the test took its checkpoint.", checker.theStateQueue.suspendAll());
			checker.checkpoint();
		} finally {
			ModelChecker.checkpointObserver = null;
			checker.theStateQueue.resumeAll();
		}
		return copies;
	}

	private void assertCutInside(File cut, String chkpt, String tmp, String[] counts, Run uncut) throws Exception {
		final File copy = copy(cut, "inside");
		assertTrue(chkpt, new File(copy, tmp).isFile());
		assertTrue(chkpt, new File(copy, chkpt).delete());
		assertArrayEquals(chkpt, counts, recovered(recover(copy), uncut));
		assertWhole(copy);
	}

	/**
	 * @return what the recovery reports to have recovered: the states found and
	 *         the states on the queue. The run has to end as the uncut run.
	 */
	private static String[] recovered(Run run, Run uncut) {
		final String message = run.checkpoint.getName();
		assertFalse(message, run.recorder.recorded(EC.GENERAL));
		assertTrue(message, run.recorder.recorded(EC.TLC_CHECKPOINT_RECOVER_END));
		assertTrue(message, run.recorder.recordedWithStringValue(EC.TLC_TEMPORAL_PROPERTY_VIOLATED, "Prop"));
		assertEquals(message, uncut.errorCode, run.errorCode);
		assertEquals(message, stats(uncut)[1], stats(run)[1]);
		assertEquals(message, stats(uncut)[2], stats(run)[2]);
		return (String[]) run.recorder.getRecords(EC.TLC_CHECKPOINT_RECOVER_END).get(0);
	}

	/** No commit is left to finish in the directory. */
	private static void assertWhole(File dir) {
		assertFalse(marker(dir).exists());
		final String[] names = dir.list();
		assertNotNull(names);
		for (final String name : names) {
			assertFalse(name, name.endsWith(".tmp") || name.equals("settings.tmp.chkpt"));
		}
		assertTrue(new File(dir, "queue.chkpt").isFile());
		assertTrue(new File(dir, SPEC + "-0.chkpt").isFile());
		assertTrue(new File(dir, "vars.chkpt").isFile());
		assertTrue(new File(dir, "dgraph_0.chkpt").isFile());
		assertTrue(new File(dir, "settings.chkpt").isFile());
	}

	private static File marker(File dir) {
		return new File(dir, ModelChecker.CHKPT_COMMIT_MARKER);
	}

	/** @return the number of the lowest pool file that the given file of a queue's checkpoint needs */
	private static int lowestPoolFile(File queue) throws IOException {
		final ValueInputStream vis = new ValueInputStream(queue);
		try {
			vis.readLongNat();
			return vis.readInt() - 1;
		} finally {
			vis.close();
		}
	}

	private static List<File> poolFilesBelow(File dir, int lowest) {
		final List<File> files = new ArrayList<File>();
		for (int i = 0; i < lowest; i++) {
			final File file = new File(dir, Integer.toString(i));
			if (file.isFile()) {
				files.add(file);
			}
		}
		return files;
	}

	private static final class Run {
		final TestMPRecorder recorder;
		final int errorCode;
		final File checkpoint;

		Run(TestMPRecorder recorder, int errorCode, File checkpoint) {
			this.recorder = recorder;
			this.errorCode = errorCode;
			this.checkpoint = checkpoint;
		}
	}

	private File copy(File checkpoint, String name) throws IOException {
		final File copy = new File(root, name + "-" + (copySeq++));
		copyDir(checkpoint, copy);
		return copy;
	}

	/** Recovers from the given directory, in place, and runs to the end. */
	private Run recover(File checkpoint) throws Exception {
		return run(SPEC, null, checkpoint);
	}

	private Run run(String config, File metaParent, File recoverFrom) throws Exception {
		resetStatics();
		TLCGlobals.metaDir = null;
		final TestMPRecorder rec = new TestMPRecorder();
		MP.setRecorder(rec);
		ToolIO.setUserDir(BASE_PATH + "checkpoint");
		final TLC tlc = new TLC();
		final List<String> args = new ArrayList<String>();
		args.add("-noGenerateSpecTE");
		// TLC checks liveness at the end only, so that it suspends the workers
		// at no time of its own.
		args.add("-lncheck");
		args.add("final");
		args.add("-workers");
		args.add("1");
		args.add("-fp");
		args.add(Integer.toString(FP));
		args.add("-seed");
		args.add(Long.toString(SEED));
		args.add("-checkpoint");
		args.add(Integer.toString(CHECKPOINT_MINUTES));
		args.add("-config");
		args.add(config);
		if (recoverFrom != null) {
			args.add("-recover");
			args.add(recoverFrom.getAbsolutePath());
		} else {
			args.add("-metadir");
			args.add(metaParent.getAbsolutePath());
		}
		args.add(SPEC);
		try {
			assertTrue(args.toString(), tlc.handleParameters(args.toArray(new String[args.size()])));
			final int code = tlc.process();
			return new Run(rec, code, recoverFrom != null ? recoverFrom : soleChild(metaParent));
		} finally {
			MP.unsubscribeRecorder(rec);
		}
	}

	private static String[] stats(Run run) {
		final List<Object> records = run.recorder.getRecords(EC.TLC_STATS);
		assertNotNull(run.checkpoint.getName(), records);
		return (String[]) records.get(0);
	}

	/**
	 * Resets what a run of TLC leaves in static fields for the next run in this
	 * JVM. Operator and variable slots live on the interned name. A later spec
	 * must not reuse a slot assigned by an earlier one. The intern table itself
	 * stays, so the parser's operator table keeps its original keys.
	 */
	private static void resetStatics() {
		try {
			// A liveness worker that finds a violation records so for the other
			// workers in a static field, and no later worker reports one.
			final Field errFound = LiveWorker.class.getDeclaredField("errFoundByThread");
			errFound.setAccessible(true);
			errFound.setInt(null, -1);
			UniqueString.setVariableCount(0);
			final Field table = InternTable.class.getDeclaredField("table");
			table.setAccessible(true);
			final UniqueString[] entries = (UniqueString[]) table.get(UniqueString.internTbl);
			final Field loc = UniqueString.class.getDeclaredField("loc");
			loc.setAccessible(true);
			if (entries == null) {
				return;
			}
			for (UniqueString entry : entries) {
				if (entry != null) {
					loc.setInt(entry, -1);
				}
			}
		} catch (ReflectiveOperationException e) {
			throw new IllegalStateException(e);
		}
	}

	private static File soleChild(File parent) {
		final File[] children = parent.listFiles(File::isDirectory);
		assertNotNull(parent.getAbsolutePath(), children);
		assertEquals(parent.getAbsolutePath(), 1, children.length);
		return children[0];
	}

	private static void copyDir(File src, File dest) throws IOException {
		if (src.isDirectory()) {
			if (!dest.exists() && !dest.mkdirs()) {
				throw new IOException("Cannot create " + dest);
			}
			final File[] children = src.listFiles();
			assertNotNull(children);
			for (File child : children) {
				copyDir(child, new File(dest, child.getName()));
			}
		} else {
			Files.copy(src.toPath(), dest.toPath());
		}
	}
}
