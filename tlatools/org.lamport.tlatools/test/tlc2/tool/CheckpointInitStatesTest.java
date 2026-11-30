package tlc2.tool;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.function.IntConsumer;

import org.junit.After;
import org.junit.Test;

import tlc2.TLC;
import tlc2.TLCGlobals;
import tlc2.TestMPRecorder;
import tlc2.output.EC;
import tlc2.output.MP;
import tlc2.tool.liveness.LiveWorker;
import tlc2.util.FP64;
import tlc2.value.RandomEnumerableValues;
import util.FileUtil;
import util.InternTable;
import util.ToolIO;
import util.UniqueString;

/**
 * A recovered liveness graph holds the initial nodes that the start of the run
 * added: of the states in the model, and of the states with one fingerprint
 * the first (see {@link tlc2.tool.liveness.AbstractDiskGraph#beginChkpt()}).
 * <p>
 * Each test runs a spec to its end, runs it again slowly and takes checkpoints
 * on the way, and recovers from each checkpoint. A recovered run has to end as
 * the run that was never cut.
 */
public class CheckpointInitStatesTest extends CommonTestCase {

	static {
		// Read by ModelChecker when that class is initialized. Set it before any
		// active use so that runs keep the checkpoint directory.
		System.setProperty(ModelChecker.class.getName() + ".vetoCleanup", "true");
	}

	private static final String SPEC = "CheckpointInitStates";
	/** The constants K and N of the configs. */
	private static final int K = 8;
	private static final int N = 6;
	private static final long SEED = 42L;
	private static final int FP = 2;
	/** A checkpoint interval so long that TLC writes no checkpoint by itself. */
	private static final int CHECKPOINT_MINUTES = Integer.MAX_VALUE / 60000;
	private static final long TIMEOUT = 120000L;
	/** The first step of ModelChecker#checkpoint (see ModelChecker#checkpointObserver). */
	private static final int BEGUN = 0;

	private final long savedSeed = RandomEnumerableValues.getSeed();
	private final long savedPoly = FP64.getIrredPoly();
	private final int savedWorkers = TLCGlobals.getNumWorkers();
	private final long savedChkpt = TLCGlobals.chkptDuration;
	private final String savedMetaDir = TLCGlobals.metaDir;
	private final String savedLnCheck = TLCGlobals.lnCheck;
	private final String savedUserDir = ToolIO.getUserDir();
	private File root;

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

	/**
	 * Under a VIEW the two initial states of the last lane have one fingerprint.
	 * The first stands for both. The second alone is consistent with the initial
	 * tableau node from which the property is violated, so a run finds no
	 * violation. A recovery that adds the second state as well makes a root of
	 * that node. From the first checkpoint, where the first state is still on
	 * the queue, the recovered run explores the root and reports a violation;
	 * from the second, where the state is explored, the root stays unexplored.
	 */
	@Test
	public void testLaterStateOfAFingerprint() throws Exception {
		// The fingerprints: K initial ones, and N more of each lane.
		final long distinct = K + (long) K * N;
		// With no more than 2K - 1 fingerprints, the initial state of the last
		// lane is not explored; with 2K, all initial states are.
		check("View", distinct, new long[] { K + 1, 2 * K }, new long[] { 2 * K - 1, distinct - 1 });
	}

	/**
	 * A CONSTRAINT excludes the two initial states of the last lane. A run adds
	 * neither to the liveness graph. A recovery that adds them makes roots that
	 * no transition reaches and that are never explored.
	 */
	@Test
	public void testInitialStateOutsideTheModel() throws Exception {
		// The fingerprints of a lane in the model: two initial ones, and N more.
		final long distinct = (K - 1) * (2L + N);
		check("Constraint", distinct, new long[] { 2 * (K - 1) + 1, distinct / 2 },
				new long[] { distinct - 1, distinct - 1 });
	}

	/**
	 * @param config   the config of the uncut run and of the recoveries; the
	 *                 config with the suffix Slow is the one of the run that is
	 *                 cut
	 * @param distinct the distinct states of the uncut run
	 * @param from     a checkpoint is taken once TLC has found this many states
	 * @param upTo     and has to hold no more than this many states
	 */
	private void check(final String config, long distinct, long[] from, long[] upTo) throws Exception {
		root = Files.createTempDirectory("tlc-checkpoint-init").toFile();

		// The run that is never cut.
		final Run uncut = run(config, new File(root, "uncut"), null);
		assertFalse(uncut.recorder.recorded(EC.GENERAL));
		assertEquals(EC.NO_ERROR, uncut.errorCode);
		assertFalse(uncut.recorder.recorded(EC.TLC_TEMPORAL_PROPERTY_VIOLATED));
		assertEquals(Long.toString(distinct), stats(uncut)[1]);
		assertEquals("0", stats(uncut)[2]);

		// The run that writes the checkpoints.
		TLCGlobals.mainChecker = null;
		final Run[] written = new Run[1];
		final Throwable[] failure = new Throwable[1];
		final Thread runner = new Thread(new Runnable() {
			public void run() {
				try {
					written[0] = CheckpointInitStatesTest.this.run(config + "Slow", new File(root, "create"), null);
				} catch (Throwable e) {
					failure[0] = e;
				}
			}
		}, "checkpoint-init");
		runner.start();
		final File[] checkpoints = new File[from.length];
		try {
			final ModelChecker checker = awaitChecker(runner);
			for (int i = 0; i < from.length; i++) {
				checkpoints[i] = checkpoint(checker, runner, from[i], upTo[i], "checkpoint" + i);
			}
		} finally {
			ModelChecker.checkpointObserver = null;
			runner.join(TIMEOUT);
		}
		assertFalse(runner.isAlive());
		assertNull(failure[0]);
		// The checkpoints do not change what the run finds.
		assertSameEnd(config + "Slow", uncut, written[0]);
		assertEquals(from.length, written[0].recorder.getRecords(EC.TLC_CHECKPOINT_END).size());

		for (int i = 0; i < checkpoints.length; i++) {
			final Run recovered = run(config, null, checkpoints[i]);
			final String message = config + ", checkpoint " + i;
			assertTrue(message, recovered.recorder.recorded(EC.TLC_CHECKPOINT_RECOVER_END));
			final String[] counts = (String[]) recovered.recorder.getRecords(EC.TLC_CHECKPOINT_RECOVER_END).get(0);
			assertTrue(message, Long.parseLong(counts[0]) <= upTo[i]);
			assertTrue(message, Long.parseLong(counts[1]) > 0L);
			assertSameEnd(message, uncut, recovered);
		}
	}

	private static void assertSameEnd(String message, Run uncut, Run run) {
		assertFalse(message, run.recorder.recorded(EC.GENERAL));
		assertEquals(message, uncut.recorder.recorded(EC.TLC_TEMPORAL_PROPERTY_VIOLATED),
				run.recorder.recorded(EC.TLC_TEMPORAL_PROPERTY_VIOLATED));
		assertEquals(message, uncut.errorCode, run.errorCode);
		assertEquals(message, stats(uncut)[1], stats(run)[1]);
		assertEquals(message, stats(uncut)[2], stats(run)[2]);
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
	 * It keeps them suspended until the checkpoint is copied.
	 *
	 * @return the copy of the checkpoint
	 */
	private File checkpoint(final ModelChecker checker, Thread runner, long from, long upTo, String name)
			throws Exception {
		final long deadline = System.currentTimeMillis() + TIMEOUT;
		while (checker.theFPSet.size() < from) {
			assertTrue("TLC has ended before the test took its checkpoint.",
					runner.isAlive() && System.currentTimeMillis() < deadline);
			Thread.sleep(1L);
		}
		final File copy = new File(root, name);
		ModelChecker.checkpointObserver = new IntConsumer() {
			public void accept(int step) {
				if (step == BEGUN) {
					// checkpoint() has resumed the workers.
					assertTrue(checker.theStateQueue.suspendAll());
				}
			}
		};
		try {
			assertTrue("TLC has ended before the test took its checkpoint.", checker.theStateQueue.suspendAll());
			final long found = checker.theFPSet.size();
			assertTrue("The checkpoint comes too late: TLC has found " + found + " states, more than " + upTo + ".",
					found <= upTo);
			checker.checkpoint();
			assertFalse(new File(checker.metadir, ModelChecker.CHKPT_COMMIT_MARKER).exists());
			copyDir(new File(checker.metadir), copy);
		} finally {
			ModelChecker.checkpointObserver = null;
			checker.theStateQueue.resumeAll();
		}
		return copy;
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

	/** Runs to the end: from the start, or from the given checkpoint, in place. */
	private Run run(String config, File metaParent, File recoverFrom) throws Exception {
		resetStatics();
		TLCGlobals.metaDir = null;
		final TestMPRecorder rec = new TestMPRecorder();
		MP.setRecorder(rec);
		ToolIO.setUserDir(BASE_PATH + SPEC);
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
