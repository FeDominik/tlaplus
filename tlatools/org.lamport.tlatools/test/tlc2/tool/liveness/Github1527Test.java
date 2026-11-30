package tlc2.tool.liveness;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import org.junit.Test;

import tlc2.output.EC;
import tlc2.output.EC.ExitStatus;
import util.FileUtil;

/**
 * Reproduces https://github.com/tlaplus/tlaplus/issues/1527.
 * <p>
 * TLC recovers from a checkpoint that was written when it had explored the
 * first states of a chain. The only behavior that violates the property ends
 * in the last state of the chain, so TLC finds the violation only if the
 * liveness graph keeps growing after the recovery.
 */
public class Github1527Test extends ModelCheckerTestCase {

	private static final String DIR = BASE_DIR + File.separator + TEST_MODEL + "Github1527" + File.separator;

	public Github1527Test() {
		super("Github1527", "Github1527", new String[] { "-recover", DIR + "checkpoint" },
				ExitStatus.VIOLATION_LIVENESS);
	}

	@Override
	public void setUp() {
		/* Recreate checkpoint.zip whenever the checkpoint format changes:
		 *
		 * 1) Set Work to 1000000 in Github1527.cfg, with which TLC explores a
		 *    few states per second
		 * 2) java -cp tla2tools.jar tlc2.TLC -workers 1 -fp 0 -seed 1 -checkpoint 1 Github1527
		 * 3) Kill TLC once it has written its first checkpoint (after a minute)
		 * 4) Replace the content of checkpoint.zip with the checkpoint in
		 *    states/, except for the settings file, which names the revision
		 *    of the TLC that wrote the checkpoint
		 * 5) Update the numbers below
		 *
		 * Work is not part of a state, so the checkpoint is valid for the
		 * Work of Github1527.cfg.
		 */
		// TLC continues to write into the directory it recovers from.
		FileUtil.deleteDir(new File(DIR + "checkpoint"), true);
		try (ZipFile zipFile = new ZipFile(DIR + "checkpoint.zip")) {
			final Enumeration<? extends ZipEntry> entries = zipFile.entries();
			while (entries.hasMoreElements()) {
				final ZipEntry zipEntry = entries.nextElement();
				final File file = new File(DIR + zipEntry.getName());
				if (zipEntry.isDirectory()) {
					file.mkdirs();
				} else {
					file.getParentFile().mkdirs();
					Files.copy(zipFile.getInputStream(zipEntry), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
				}
			}
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
		super.setUp();
	}

	@Override
	protected boolean runWithDebugger() {
		return false;
	}

	@Override
	protected boolean noGenerateSpec() {
		return true;
	}

	@Override
	protected boolean doCoverage() {
		return false;
	}

	@Override
	protected boolean doDump() {
		return false;
	}

	@Override
	protected boolean doDumpTrace() {
		return false;
	}

	@Test
	public void testSpec() {
		assertTrue(recorder.recorded(EC.TLC_CHECKPOINT_RECOVER_START));
		// Recovery completed. 397 states examined. 1 states on queue.
		assertTrue(recorder.recordedWithStringValues(EC.TLC_CHECKPOINT_RECOVER_END, "397", "1"));
		assertTrue(recorder.recorded(EC.TLC_FINISHED));
		assertTrue(recorder.recordedWithStringValues(EC.TLC_STATS, "1002", "1001", "0"));
		assertFalse(recorder.recorded(EC.GENERAL));

		// The violation lies in the part of the graph that TLC creates after
		// the recovery.
		assertTrue(recorder.recordedWithStringValue(EC.TLC_TEMPORAL_PROPERTY_VIOLATED, "Prop"));
		assertTrue(recorder.recorded(EC.TLC_COUNTER_EXAMPLE));

		assertTrue(recorder.recorded(EC.TLC_STATE_PRINT2));
		final List<String> expectedTrace = new ArrayList<String>(1001);
		for (int x = 0; x <= 1000; x++) {
			expectedTrace.add("x = " + x);
		}
		assertTraceWith(recorder.getRecords(EC.TLC_STATE_PRINT2), expectedTrace);
		assertStuttering(1002);
	}
}
