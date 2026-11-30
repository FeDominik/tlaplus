package tlc2.tool;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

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
 * A run that ends on a violation while the queue is not empty, with the
 * checkpoint interval given, takes a checkpoint as it cleans up
 * (ModelChecker#cleanup). TLC has finished the queue by then, and the queue's
 * pool writer has exited, but a worker that still finishes its state goes on
 * enqueueing and hands the writer a full buffer. The checkpoint has to write
 * that buffer itself, and TLC has to return.
 */
public class CheckpointFinishedQueueTest extends CommonTestCase {

	static {
		// Read by ModelChecker when that class is initialized. Set it before any
		// active use so that runs keep the checkpoint directory.
		System.setProperty(ModelChecker.class.getName() + ".vetoCleanup", "true");
	}

	private static final String SPEC = "CheckpointFinishedQueue";
	/** The constant Fan of the config. */
	private static final int FAN = 20000;
	private static final long SEED = 42L;
	private static final int FP = 2;
	/**
	 * A checkpoint interval that is given, so that ModelChecker#cleanup takes a
	 * checkpoint, and so long that TLC writes no checkpoint by itself.
	 */
	private static final int CHECKPOINT_MINUTES = 60;
	private static final long TIMEOUT = 120000L;

	private final long savedSeed = RandomEnumerableValues.getSeed();
	private final long savedPoly = FP64.getIrredPoly();
	private final int savedWorkers = TLCGlobals.getNumWorkers();
	private final long savedChkpt = TLCGlobals.chkptDuration;
	private final String savedMetaDir = TLCGlobals.metaDir;
	private final String savedUserDir = ToolIO.getUserDir();
	private File root;

	@After
	public void restoreGlobals() {
		RandomEnumerableValues.setSeed(savedSeed);
		FP64.Init(savedPoly);
		TLCGlobals.setNumWorkers(savedWorkers);
		TLCGlobals.chkptDuration = savedChkpt;
		TLCGlobals.metaDir = savedMetaDir;
		ToolIO.setUserDir(savedUserDir);
		resetStatics();
		if (root != null) {
			FileUtil.deleteDir(root, true);
		}
	}

	/**
	 * Two workers: one finds the violation in lane A while the other still
	 * computes the successors of the initial state of lane B, which it enqueues
	 * once TLC has finished the queue; they fill more than one buffer. The run
	 * returns and leaves a checkpoint, from which a run recovers the whole queue.
	 */
	@Test
	public void testCheckpointWhileCleaningUp() throws Exception {
		root = Files.createTempDirectory("tlc-checkpoint-finished").toFile();
		final File metaParent = new File(root, "run");

		final Run cut = run(metaParent, null);
		assertFalse(describe(cut), cut.recorder.recorded(EC.GENERAL));
		assertEquals(describe(cut), EC.TLC_INVARIANT_VIOLATED_BEHAVIOR, cut.errorCode);
		assertTrue(describe(cut), cut.recorder.recordedWithStringValue(EC.TLC_INVARIANT_VIOLATED_BEHAVIOR, "Inv"));
		// The checkpoint of the cleanup.
		assertNotNull(describe(cut), cut.recorder.getRecords(EC.TLC_CHECKPOINT_END));
		assertEquals(describe(cut), 1, cut.recorder.getRecords(EC.TLC_CHECKPOINT_END).size());
		// The successors of lane B are on the queue, more than a pool file holds.
		final long queued = Long.parseLong(stats(cut)[2]);
		assertEquals(describe(cut), FAN, queued);

		final Run recovered = run(null, soleChild(metaParent));
		assertFalse(describe(recovered), recovered.recorder.recorded(EC.GENERAL));
		assertTrue(describe(recovered), recovered.recorder.recorded(EC.TLC_CHECKPOINT_RECOVER_END));
		final String[] counts = (String[]) recovered.recorder.getRecords(EC.TLC_CHECKPOINT_RECOVER_END).get(0);
		assertEquals(describe(recovered), stats(cut)[1], counts[0]);
		assertEquals(describe(recovered), Long.toString(queued), counts[1]);
		assertEquals(describe(recovered), EC.NO_ERROR, recovered.errorCode);
		assertEquals(describe(recovered), stats(cut)[1], stats(recovered)[1]);
		assertEquals(describe(recovered), "0", stats(recovered)[2]);
	}

	private static final class Run {
		final TestMPRecorder recorder;
		final int errorCode;

		Run(TestMPRecorder recorder, int errorCode) {
			this.recorder = recorder;
			this.errorCode = errorCode;
		}
	}

	/**
	 * Runs to the end, from the start or from the given checkpoint, in place, in
	 * a thread of its own, and fails if TLC does not return in time.
	 */
	private Run run(File metaParent, File recoverFrom) throws Exception {
		resetStatics();
		TLCGlobals.metaDir = null;
		final TestMPRecorder rec = new TestMPRecorder();
		MP.setRecorder(rec);
		ToolIO.setUserDir(BASE_PATH + SPEC);
		final TLC tlc = new TLC();
		final List<String> args = new ArrayList<String>();
		args.add("-noGenerateSpecTE");
		args.add("-deadlock");
		args.add("-workers");
		args.add("2");
		args.add("-fp");
		args.add(Integer.toString(FP));
		args.add("-seed");
		args.add(Long.toString(SEED));
		args.add("-checkpoint");
		args.add(Integer.toString(CHECKPOINT_MINUTES));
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
			final int[] code = new int[1];
			final Throwable[] failure = new Throwable[1];
			final Thread runner = new Thread(new Runnable() {
				public void run() {
					try {
						code[0] = tlc.process();
					} catch (Throwable e) {
						failure[0] = e;
					}
				}
			}, "checkpoint-finished-queue");
			runner.setDaemon(true);
			runner.start();
			runner.join(TIMEOUT);
			assertFalse("TLC has not returned after " + TIMEOUT + " ms.", runner.isAlive());
			assertNull(failure[0]);
			return new Run(rec, code[0]);
		} finally {
			MP.unsubscribeRecorder(rec);
		}
	}

	private static String[] stats(Run run) {
		final List<Object> records = run.recorder.getRecords(EC.TLC_STATS);
		assertNotNull(describe(run), records);
		return (String[]) records.get(0);
	}

	/** What a run has reported, for the message of a failed assertion. */
	private static String describe(Run run) {
		final StringBuilder text = new StringBuilder("\nexit code " + run.errorCode);
		for (int ec : new int[] { EC.GENERAL, EC.TLC_INVARIANT_VIOLATED_BEHAVIOR, EC.TLC_CHECKPOINT_END,
				EC.TLC_CHECKPOINT_RECOVER_END, EC.TLC_STATS }) {
			final List<Object> records = run.recorder.getRecords(ec);
			if (records != null) {
				final Object first = records.get(0);
				text.append("\n").append(ec).append(": ").append(
						first instanceof String[] ? java.util.Arrays.toString((String[]) first) : String.valueOf(first));
			}
		}
		return text.toString();
	}

	/**
	 * Resets what a run of TLC leaves in static fields for the next run in this
	 * JVM. Operator and variable slots live on the interned name. A later spec
	 * must not reuse a slot assigned by an earlier one. The intern table itself
	 * stays, so the parser's operator table keeps its original keys.
	 */
	private static void resetStatics() {
		try {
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
}
