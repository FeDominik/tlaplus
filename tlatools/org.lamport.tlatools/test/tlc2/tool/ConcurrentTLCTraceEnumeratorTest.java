package tlc2.tool;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.NoSuchElementException;

import org.junit.Test;

import tlc2.tool.TLCTrace.Enumerator;

/**
 * Recovery rebuilds the fingerprint set from the trace files of all workers. A
 * worker other than the first writes a record only once it finds a new state,
 * so its file can be empty while the file of a later worker is not.
 */
public class ConcurrentTLCTraceEnumeratorTest {

	@Test
	public void testEmptyFileBetweenTwoFiles() throws IOException {
		assertEnumerates(new long[][] { { 1L, 2L }, {}, { 3L } }, 1L, 2L, 3L);
	}

	@Test
	public void testEmptyFilesBeforeTheLast() throws IOException {
		assertEnumerates(new long[][] { {}, {}, { 4L, 5L } }, 4L, 5L);
	}

	@Test
	public void testEmptyFilesAfterTheFirst() throws IOException {
		assertEnumerates(new long[][] { { 6L }, {}, {}, {} }, 6L);
	}

	@Test
	public void testEmptyFilesBetweenAndAfter() throws IOException {
		assertEnumerates(new long[][] { { 7L }, { 8L }, {}, {}, { 9L }, {} }, 7L, 8L, 9L);
	}

	@Test
	public void testAllFilesEmpty() throws IOException {
		assertEnumerates(new long[][] { {}, {} });
	}

	@Test
	public void testNoFileEmpty() throws IOException {
		assertEnumerates(new long[][] { { 10L }, { 11L, 12L }, { 13L } }, 10L, 11L, 12L, 13L);
	}

	@Test
	public void testClosesEveryFile() throws IOException {
		final Fingerprints[] files = files(new long[][] { { 1L }, {}, { 2L } });
		final Enumerator elements = new ConcurrentTLCTrace.WorkersEnumerator(files);
		while (elements.nextPos() != -1L) {
			elements.nextFP();
		}
		elements.close();
		for (Fingerprints file : files) {
			assertTrue(file.closed);
		}
	}

	private static void assertEnumerates(final long[][] perWorker, final long... expected) throws IOException {
		final Enumerator elements = new ConcurrentTLCTrace.WorkersEnumerator(files(perWorker));
		final List<Long> actual = new ArrayList<>();
		while (elements.nextPos() != -1L) {
			actual.add(elements.nextFP());
		}
		final List<Long> want = new ArrayList<>();
		for (long fp : expected) {
			want.add(fp);
		}
		assertEquals(Arrays.deepToString(perWorker), want, actual);
		// The end of the enumeration stays the end.
		assertEquals(-1L, elements.nextPos());
		try {
			elements.nextFP();
			fail("nextFP after the last fingerprint");
		} catch (NoSuchElementException expectedException) {
			// The end of the enumeration.
		}
	}

	private static Fingerprints[] files(final long[][] perWorker) {
		final Fingerprints[] files = new Fingerprints[perWorker.length];
		for (int i = 0; i < perWorker.length; i++) {
			files[i] = new Fingerprints(perWorker[i]);
		}
		return files;
	}

	private static final class Fingerprints implements ConcurrentTLCTrace.FingerprintEnumerator {
		private final long[] fps;
		private int next = 0;
		private boolean closed = false;

		Fingerprints(final long[] fps) {
			this.fps = fps;
		}

		@Override
		public boolean hasMoreFP() {
			return next < fps.length;
		}

		@Override
		public long nextFP() throws IOException {
			if (next >= fps.length) {
				throw new IOException("read past the end of a trace file");
			}
			return fps[next++];
		}

		@Override
		public void close() {
			closed = true;
		}
	}
}
