package tlc2.tool;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.function.IntConsumer;

import org.junit.After;
import org.junit.Test;

import tlc2.TLC;
import tlc2.TLCGlobals;
import tlc2.TestMPRecorder;
import tlc2.output.EC;
import tlc2.output.MP;
import tlc2.tool.CheckpointSettings.NotCheckpointed;
import tlc2.tool.liveness.LiveWorker;
import tlc2.util.FP64;
import tlc2.value.RandomEnumerableValues;
import util.FileUtil;
import util.InternTable;
import util.ToolIO;
import util.UniqueString;

/**
 * No part of a checkpoint holds the registers of TLCSet, the system properties
 * that TLCSet sets, the model values that TLCModelValue makes at run time, nor
 * the counts and the clock behind TLCGet("generated"), ("diameter"),
 * ("duration") and ("stats"). A recovery refuses a checkpoint of a run that has
 * set or made one of the former, and a recovered run fails where it evaluates
 * one of the latter (see {@link CheckpointSettings.NotCheckpointed}).
 * <p>
 * Each test runs a spec to its end, runs it again slowly and takes checkpoints
 * on the way, and recovers from each checkpoint.
 */
public class CheckpointNotCheckpointedTest extends CommonTestCase {

	static {
		// Read by ModelChecker when that class is initialized. Set it before any
		// active use so that runs keep the checkpoint directory.
		System.setProperty(ModelChecker.class.getName() + ".vetoCleanup", "true");
	}

	private static final String DIR = "CheckpointNotCheckpointed";
	private static final String SPEC = "CheckpointNotCheckpointed";
	/** Makes the spec slow where it is "true" (see Work in the spec). */
	private static final String SLOW = CheckpointNotCheckpointedTest.class.getName() + ".slow";
	/** The system property that the ASSUME of the spec with the suffix Assume sets. */
	private static final String ASSUMED = CheckpointNotCheckpointedTest.class.getName() + ".assumed";
	/** The constants N, M and D of the spec. */
	private static final int N = 40;
	private static final int M = 4;
	private static final int D = 20;
	/** The states of x = 0 to N. */
	private static final long DISTINCT = N + 1;
	/** A checkpoint is taken once TLC has found this many states, and before it has found more than UP_TO. */
	private static final long FROM = 5;
	private static final long UP_TO = 12;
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
	private final int savedCoverage = TLCGlobals.coverageInterval;
	private File root;
	private int copies;
	/** Whether the runs report coverage. */
	private boolean coverage;

	@After
	public void restoreGlobals() {
		ModelChecker.checkpointObserver = null;
		System.clearProperty(SLOW);
		System.clearProperty(ASSUMED);
		RandomEnumerableValues.setSeed(savedSeed);
		FP64.Init(savedPoly);
		TLCGlobals.setNumWorkers(savedWorkers);
		TLCGlobals.chkptDuration = savedChkpt;
		TLCGlobals.metaDir = savedMetaDir;
		TLCGlobals.lnCheck = savedLnCheck;
		ToolIO.setUserDir(savedUserDir);
		TLCGlobals.coverageInterval = savedCoverage;
		resetStatics();
		if (root != null) {
			FileUtil.deleteDir(root, true);
		}
	}

	/**
	 * ASSUME sets a register and a system property, and a recovered run does not
	 * evaluate ASSUME: the invariant that reads the register would find it
	 * undefined.
	 */
	@Test
	public void testRegisterAndPropertySetInAssume() throws Exception {
		assertRefused(SPEC + "Assume", "Assume", EnumSet.of(NotCheckpointed.REGISTERS, NotCheckpointed.SYSTEM_PROPERTIES));
	}

	/**
	 * The next-state relation makes a model value, which the states on the queue
	 * hold by the number of its creation. A recovered run has not made it.
	 */
	@Test
	public void testModelValueMadeAtRunTime() throws Exception {
		assertRefused(SPEC, "ModelValue", EnumSet.of(NotCheckpointed.MODEL_VALUES));
	}

	/**
	 * The next-state relation sets a named register, TLCSet("s:named", x), as
	 * the operators of the module _Possible do, from the first step on. A
	 * recovered run would find the register undefined, or would count again
	 * from what it sets after the checkpoint.
	 */
	@Test
	public void testNamedRegisterSetInTheNextStateRelation() throws Exception {
		assertRefused(SPEC, "Named", EnumSet.of(NotCheckpointed.REGISTERS));
	}

	/**
	 * The invariant reads TLCGet("generated") only once x exceeds C, past the
	 * checkpoint. A recovered run counts again from the states it has found, and
	 * the invariant would fail there.
	 */
	@Test
	public void testGeneratedInAnInvariant() throws Exception {
		final Run recovered = recoverOnce("Generated");
		assertEquals(describe(recovered), EC.TLC_INVARIANT_EVALUATION_FAILED, recovered.errorCode);
		assertNotRecovered(recovered, EC.TLC_INVARIANT_EVALUATION_FAILED, 1, "generated");
		assertFalse(describe(recovered), recovered.recorder.recorded(EC.TLC_INVARIANT_VIOLATED_BEHAVIOR));
	}

	/**
	 * The invariant reads TLCGet("diameter") only once x exceeds C, past the
	 * checkpoint. The workers of a recovered run count their levels again from
	 * zero.
	 */
	@Test
	public void testDiameterInAnInvariant() throws Exception {
		final Run recovered = recoverOnce("Diameter");
		assertEquals(describe(recovered), EC.TLC_INVARIANT_EVALUATION_FAILED, recovered.errorCode);
		assertNotRecovered(recovered, EC.TLC_INVARIANT_EVALUATION_FAILED, 1, "diameter");
		assertFalse(describe(recovered), recovered.recorder.recorded(EC.TLC_INVARIANT_VIOLATED_BEHAVIOR));
	}

	/**
	 * The constraint reads TLCGet("duration") only once x exceeds C, past the
	 * checkpoint. TLC reports an error in a constraint as any error of the
	 * next-state relation, with the trace that leads to it.
	 */
	@Test
	public void testDurationInAConstraint() throws Exception {
		final Run recovered = recoverOnce("Clock");
		assertNotEquals(describe(recovered), EC.NO_ERROR, recovered.errorCode);
		assertTrue(describe(recovered),
				recovered.recorder.recordedWithStringValue(EC.TLC_MODULE_TLCGET_NOT_RECOVERED, "duration"));
	}

	/**
	 * The postcondition reads TLCGet("stats"), whose count of generated states a
	 * recovered run starts again from the states it has found.
	 */
	@Test
	public void testStatsInAPostcondition() throws Exception {
		final Run recovered = recoverOnce("Counts");
		assertEquals(describe(recovered), EC.TLC_POSTCONDITION_EVALUATION_ERROR, recovered.errorCode);
		assertNotRecovered(recovered, EC.TLC_POSTCONDITION_EVALUATION_ERROR, 2, "stats");
		assertFalse(describe(recovered), recovered.recorder.recorded(EC.TLC_POSTCONDITION_FALSE));
	}

	/**
	 * The invariant reads TLCGet("spec") once x exceeds C. A recovery restores
	 * the record, unless the run reports coverage: then it holds the counts of
	 * coverage, which a recovered run starts again.
	 */
	@Test
	public void testSpecWithAndWithoutCoverage() throws Exception {
		final Run uncut = uncut(SPEC, "SpecRead");
		assertSameEnd("SpecRead", uncut, recover(SPEC, "SpecRead", cut(SPEC, "SpecRead", uncut, FROM, UP_TO)));

		coverage = true;
		final Run recovered = recoverOnce("SpecRead");
		assertEquals(describe(recovered), EC.TLC_INVARIANT_EVALUATION_FAILED, recovered.errorCode);
		assertNotRecovered(recovered, EC.TLC_INVARIANT_EVALUATION_FAILED, 1, "spec");
	}

	/** A spec that sets nothing a checkpoint does not hold recovers as before. */
	@Test
	public void testNothingNotCheckpointed() throws Exception {
		final Run uncut = uncut(SPEC, "Plain");
		assertSameEnd("Plain", uncut, recover(SPEC, "Plain", cut(SPEC, "Plain", uncut, FROM, UP_TO)));
	}

	/**
	 * TLCSet("exit", FALSE) sets no register, and the invariant reads values that
	 * a recovery restores: the level, the distinct states, the queue, the config,
	 * a register that no run has set, and a system property.
	 */
	@Test
	public void testExitAndRestoredValues() throws Exception {
		final Run uncut = uncut(SPEC, "Exit");
		assertSameEnd("Exit", uncut, recover(SPEC, "Exit", cut(SPEC, "Exit", uncut, FROM, UP_TO)));
	}

	/**
	 * The next-state relation sets a register only once x has reached D. A
	 * checkpoint from before recovers; the recovered run then sets the register,
	 * and a recovery refuses the checkpoint the recovered run writes after.
	 */
	@Test
	public void testRecoveredRunThatSetsARegister() throws Exception {
		final Run uncut = uncut(SPEC, "Later");
		final File before = cut(SPEC, "Later", uncut, FROM, UP_TO);
		assertSameEnd("Later, before", uncut, recover(SPEC, "Later", before));

		// The recovered run, slowly, with a checkpoint once it has set the register.
		final File again = copy(before);
		final Run[] recovered = new Run[1];
		final File after = checkpointWhileRunning(D + 3, N - 6, recovered, new Body() {
			public Run run() throws Exception {
				return CheckpointNotCheckpointedTest.this.run(SPEC, "Later", null, again, true);
			}
		});
		assertTrue(describe(recovered[0]), recovered[0].recorder.recorded(EC.TLC_CHECKPOINT_RECOVER_END));
		assertSameEnd("Later, recovered slowly", uncut, recovered[0]);
		assertEquals(EnumSet.of(NotCheckpointed.REGISTERS), CheckpointSettings.notCheckpointed(after.getPath()));

		final Run refused = recover(SPEC, "Later", after);
		assertRefusal(refused, EnumSet.of(NotCheckpointed.REGISTERS));
	}

	private Run recoverOnce(String config) throws Exception {
		final Run uncut = uncut(SPEC, config);
		final File checkpoint = cut(SPEC, config, uncut, FROM, UP_TO);
		assertTrue(CheckpointSettings.notCheckpointed(checkpoint.getPath()).isEmpty());
		final Run recovered = recover(SPEC, config, checkpoint);
		assertTrue(describe(recovered), recovered.recorder.recorded(EC.TLC_CHECKPOINT_RECOVER_END));
		return recovered;
	}

	private void assertRefused(String spec, String config, Set<NotCheckpointed> expected) throws Exception {
		final Run uncut = uncut(spec, config);
		final File checkpoint = cut(spec, config, uncut, FROM, UP_TO);
		assertEquals(expected, CheckpointSettings.notCheckpointed(checkpoint.getPath()));
		final Run recovered = recover(spec, config, checkpoint);
		assertRefusal(recovered, expected);
	}

	private static void assertRefusal(Run run, Set<NotCheckpointed> expected) {
		assertEquals(describe(run), EC.TLC_CHECKPOINT_RECOVER_INCOMPLETE, run.errorCode);
		assertTrue(describe(run), run.recorder.recordedWithStringValueAt(EC.TLC_CHECKPOINT_RECOVER_INCOMPLETE,
				CheckpointSettings.describe(expected), 1));
		// The refusal comes before any part is read and any state is explored.
		assertFalse(describe(run), run.recorder.recorded(EC.TLC_CHECKPOINT_RECOVER_START));
		assertFalse(describe(run), run.recorder.recorded(EC.TLC_CHECKPOINT_RECOVER_END));
		assertFalse(describe(run), run.recorder.recorded(EC.TLC_STATS));
	}

	/** The run has reported that a TLCGet value is not held, in the message of the error {@code ec}. */
	private static void assertNotRecovered(Run run, int ec, int index, String value) {
		final List<Object> records = run.recorder.getRecords(ec);
		assertNotNull(describe(run), records);
		final String message = ((String[]) records.get(0))[index];
		assertTrue(message, message.contains("TLCGet(" + value + ") cannot be evaluated in a run recovered from a checkpoint"));
	}

	/** The run that is never cut, which must end without an error. */
	private Run uncut(String spec, String config) throws Exception {
		if (root == null) {
			root = Files.createTempDirectory("tlc-checkpoint-notcheckpointed").toFile();
		}
		final Run uncut = run(spec, config, new File(root, "uncut-" + config), null, false);
		assertEquals(describe(uncut), EC.NO_ERROR, uncut.errorCode);
		assertFalse(describe(uncut), uncut.recorder.recorded(EC.GENERAL));
		assertEquals(Long.toString(DISTINCT), stats(uncut)[1]);
		return uncut;
	}

	/** Runs slowly, takes a checkpoint on the way, and returns a copy of it. */
	private File cut(final String spec, final String config, Run uncut, long from, long upTo) throws Exception {
		final Run[] written = new Run[1];
		final File checkpoint = checkpointWhileRunning(from, upTo, written, new Body() {
			public Run run() throws Exception {
				return CheckpointNotCheckpointedTest.this.run(spec, config, new File(root, "cut-" + config), null,
						true);
			}
		});
		// The checkpoint does not change what the run finds.
		assertSameEnd(config + ", cut", uncut, written[0]);
		assertEquals(1, written[0].recorder.getRecords(EC.TLC_CHECKPOINT_END).size());
		return checkpoint;
	}

	private interface Body {
		Run run() throws Exception;
	}

	private File checkpointWhileRunning(long from, long upTo, Run[] result, final Body body) throws Exception {
		TLCGlobals.mainChecker = null;
		final Throwable[] failure = new Throwable[1];
		final Thread runner = new Thread(new Runnable() {
			public void run() {
				try {
					result[0] = body.run();
				} catch (Throwable e) {
					failure[0] = e;
				}
			}
		}, "checkpoint-notcheckpointed");
		runner.start();
		final File checkpoint;
		try {
			checkpoint = checkpoint(awaitChecker(runner), runner, from, upTo);
		} finally {
			ModelChecker.checkpointObserver = null;
			runner.join(TIMEOUT);
		}
		assertFalse(runner.isAlive());
		assertNull(failure[0]);
		return checkpoint;
	}

	/** Recovers from a copy of the given checkpoint, in place. */
	private Run recover(String spec, String config, File checkpoint) throws Exception {
		return run(spec, config, null, copy(checkpoint), false);
	}

	private File copy(File checkpoint) throws IOException {
		final File copy = new File(root, "copy" + (copies++));
		copyDir(checkpoint, copy);
		return copy;
	}

	private static void assertSameEnd(String message, Run uncut, Run run) {
		assertFalse(message + describe(run), run.recorder.recorded(EC.GENERAL));
		assertEquals(message + describe(run), uncut.errorCode, run.errorCode);
		assertEquals(message + describe(run), stats(uncut)[1], stats(run)[1]);
		assertEquals(message + describe(run), stats(uncut)[2], stats(run)[2]);
	}

	/** What a run has reported, for the message of a failed assertion. */
	private static String describe(Run run) {
		final StringBuilder text = new StringBuilder("\nexit code " + run.errorCode);
		for (int ec : new int[] { EC.GENERAL, EC.TLC_CHECKPOINT_RECOVER_INCOMPLETE, EC.TLC_MODULE_TLCGET_NOT_RECOVERED,
				EC.TLC_MODULE_TLCGET_UNDEFINED, EC.TLC_INVARIANT_EVALUATION_FAILED, EC.TLC_INVARIANT_VIOLATED_BEHAVIOR,
				EC.TLC_POSTCONDITION_FALSE, EC.TLC_POSTCONDITION_EVALUATION_ERROR, EC.TLC_STATE_PRINT2,
				EC.TLC_CHECKPOINT_RECOVER_END, EC.TLC_STATS }) {
			final List<Object> records = run.recorder.getRecords(ec);
			if (records != null) {
				final Object first = records.get(0);
				text.append("\n").append(ec).append(": ")
						.append(first instanceof String[] ? Arrays.toString((String[]) first) : String.valueOf(first));
			}
		}
		return text.toString();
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
	private File checkpoint(final ModelChecker checker, Thread runner, long from, long upTo) throws Exception {
		final long deadline = System.currentTimeMillis() + TIMEOUT;
		while (checker.theFPSet.size() < from) {
			assertTrue("TLC has ended before the test took its checkpoint.",
					runner.isAlive() && System.currentTimeMillis() < deadline);
			Thread.sleep(1L);
		}
		final File copy = new File(root, "checkpoint" + (copies++));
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

		Run(TestMPRecorder recorder, int errorCode) {
			this.recorder = recorder;
			this.errorCode = errorCode;
		}
	}

	/** Runs to the end: from the start, or from the given checkpoint, in place. */
	private Run run(String spec, String config, File metaParent, File recoverFrom, boolean slow) throws Exception {
		resetStatics();
		if (slow) {
			System.setProperty(SLOW, "true");
		} else {
			System.clearProperty(SLOW);
		}
		System.clearProperty(ASSUMED);
		TLCGlobals.metaDir = null;
		TLCGlobals.coverageInterval = -1;
		final TestMPRecorder rec = new TestMPRecorder();
		MP.setRecorder(rec);
		ToolIO.setUserDir(BASE_PATH + DIR);
		final TLC tlc = new TLC();
		final List<String> args = new ArrayList<String>();
		args.add("-noGenerateSpecTE");
		args.add("-workers");
		args.add("1");
		args.add("-fp");
		args.add(Integer.toString(FP));
		args.add("-seed");
		args.add(Long.toString(SEED));
		args.add("-checkpoint");
		args.add(Integer.toString(CHECKPOINT_MINUTES));
		if (coverage) {
			args.add("-coverage");
			args.add("1");
		}
		args.add("-config");
		args.add(config);
		if (recoverFrom != null) {
			args.add("-recover");
			args.add(recoverFrom.getAbsolutePath());
		} else {
			args.add("-metadir");
			args.add(metaParent.getAbsolutePath());
		}
		args.add(spec);
		try {
			assertTrue(args.toString(), tlc.handleParameters(args.toArray(new String[args.size()])));
			return new Run(rec, tlc.process());
		} finally {
			MP.unsubscribeRecorder(rec);
		}
	}

	private static String[] stats(Run run) {
		final List<Object> records = run.recorder.getRecords(EC.TLC_STATS);
		assertNotNull(describe(run), records);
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
