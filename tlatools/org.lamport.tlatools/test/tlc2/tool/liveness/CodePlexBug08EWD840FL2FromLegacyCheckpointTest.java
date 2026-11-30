package tlc2.tool.liveness;

import static org.junit.Assert.assertEquals;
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
import util.Assert.TLCRuntimeException;
import util.FileUtil;

/**
 * checkpoint-legacy.zip holds the checkpoint that CodePlexBug08EWD840FL2FromCheckpointTest
 * recovered from until the checkpoint of a liveness graph named its format. Its
 * graph's checkpoint holds the two positions of the graph's files alone, and
 * not the part of the node-pointer table that is in memory only. TLC refuses to
 * recover from it, ends with an error, and leaves the graph's files as they are.
 */
public class CodePlexBug08EWD840FL2FromLegacyCheckpointTest extends ModelCheckerTestCase {

	private static final String DIR = BASE_DIR + File.separator + TEST_MODEL + "CodePlexBug08" + File.separator;
	private static final String CHECKPOINT = DIR + "checkpoint-legacy";

	public CodePlexBug08EWD840FL2FromLegacyCheckpointTest() {
		super("EWD840MC2", "CodePlexBug08", new String[] { "-gzip", "-recover", CHECKPOINT }, ExitStatus.ERROR);
	}

	@Override
	public void setUp() {
		// TLC writes into the directory it recovers from. The zip's entries are
		// under checkpoint/, which CodePlexBug08EWD840FL2FromCheckpointTest
		// extracts its own checkpoint into.
		FileUtil.deleteDir(new File(CHECKPOINT), true);
		try (ZipFile zipFile = new ZipFile(DIR + "checkpoint-legacy.zip")) {
			final Enumeration<? extends ZipEntry> entries = zipFile.entries();
			while (entries.hasMoreElements()) {
				final ZipEntry zipEntry = entries.nextElement();
				final File file = new File(DIR + zipEntry.getName().replaceFirst("^checkpoint/", "checkpoint-legacy/"));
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

	@Override
	protected int getNumberOfThreads() {
		return 3;
	}

	@Test
	public void testSpec() {
		assertTrue(recorder.recorded(EC.TLC_CHECKPOINT_RECOVER_START));
		assertTrue(recorder.recorded(EC.TLC_CHECKPOINT_RECOVER_LIVENESS_GRAPH));
		// The error that TLC printed, which ended the run. MP#getMessage records
		// the error's parameters as well.
		final List<TLCRuntimeException> refusals = new ArrayList<>();
		for (final Object record : recorder.getRecords(EC.TLC_CHECKPOINT_RECOVER_LIVENESS_GRAPH)) {
			final Object[] objects = (Object[]) record;
			if (objects.length == 1 && objects[0] instanceof TLCRuntimeException) {
				refusals.add((TLCRuntimeException) objects[0]);
			}
		}
		assertEquals(1, refusals.size());
		final TLCRuntimeException refusal = refusals.get(0);
		assertEquals(new File(CHECKPOINT, "dgraph_0.chkpt").getAbsolutePath(),
				new File(refusal.parameters[0]).getAbsolutePath());
		assertTrue(refusal.parameters[1], refusal.parameters[1].contains("lacks the mark"));

		assertFalse(recorder.recorded(EC.TLC_CHECKPOINT_RECOVER_END));
		assertFalse(recorder.recorded(EC.TLC_TEMPORAL_PROPERTY_VIOLATED));
		assertFalse(recorder.recorded(EC.TLC_STATS));
		assertFalse(recorder.recorded(EC.GENERAL));
		assertTrue(recorder.recorded(EC.TLC_FINISHED));

		// The refusal leaves the graph's files as checkpoint-legacy.zip holds them.
		assertEquals(54038132L, new File(CHECKPOINT, "nodes_0").length());
		assertEquals(831296L, new File(CHECKPOINT, "ptrs_0").length());
	}
}
