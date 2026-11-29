package tlc2.tool.queue;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Field;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import tlc2.tool.TLCState;

/**
 * A checkpoint of a disk queue names a range of pool files, and a recovery
 * reads them. The checkpoint holds only if every file of the range is written
 * when the checkpoint commits, and stays on disk until a later checkpoint
 * replaces it.
 */
public class DiskQueuePoolFileCheckpointTest {

	/** The number of states in a pool file. */
	private static final int BUF = Integer.getInteger(DiskStateQueue.class.getName() + ".BufSize", 8192);

	@Rule
	public final TemporaryFolder temporaryFolder = new TemporaryFolder();

	private TLCState originalEmpty;

	@Before
	public void setUp() {
		this.originalEmpty = TLCState.Empty;
		TLCState.Empty = new Numbered(0L);
	}

	@After
	public void tearDown() {
		TLCState.Empty = this.originalEmpty;
	}

	@Test
	public void testDiskStateQueueCheckpointWaitsForTheWriter() throws Exception {
		assertCheckpointWaitsForTheWriter(new Factory() {
			public IStateQueue create(String dir) {
				return new DiskStateQueue(dir);
			}

			public Object writer(IStateQueue queue) {
				return ((DiskStateQueue) queue).writer;
			}
		});
	}

	@Test
	public void testDiskByteArrayQueueCheckpointWaitsForTheWriter() throws Exception {
		assertCheckpointWaitsForTheWriter(new Factory() {
			public IStateQueue create(String dir) {
				return new DiskByteArrayQueue(dir);
			}

			public Object writer(IStateQueue queue) throws ReflectiveOperationException {
				return field(DiskByteArrayQueue.class, "writer").get(queue);
			}
		});
	}

	/**
	 * Hands a full buffer to the writer while this thread holds the writer's
	 * monitor, so that the writer cannot write it, and takes a checkpoint. The
	 * checkpoint names the file, which therefore has to be written once the
	 * checkpoint begins.
	 */
	private void assertCheckpointWaitsForTheWriter(final Factory factory) throws Exception {
		final File dir = this.temporaryFolder.newFolder();
		final IStateQueue queue = factory.create(dir.getAbsolutePath());
		final int count = BUF + 1;
		try {
			final Object writer = factory.writer(queue);
			synchronized (writer) {
				// The last enqueue finds the buffer full and hands it to the writer as pool file 0.
				enqueue(queue, 0, count);
				queue.beginChkpt();
				assertTrue("The checkpoint names pool file 0, which is not written", new File(dir, "0").isFile());
			}
			queue.commitChkpt();
		} finally {
			queue.finishAll();
		}
		assertRecovers(factory, dir, 0, count);
	}

	private static void enqueue(final IStateQueue queue, final long from, final int count) {
		for (int i = 0; i < count; i++) {
			queue.enqueue(new Numbered(from + i));
		}
	}

	/**
	 * Recovers a new queue from the checkpoint in dir and dequeues all its states.
	 */
	private static void assertRecovers(final Factory factory, final File dir, final long from, final int count)
			throws Exception {
		final IStateQueue queue = factory.create(dir.getAbsolutePath());
		try {
			queue.recover();
			assertEquals(count, queue.size());
			for (int i = 0; i < count; i++) {
				assertEquals(from + i, queue.dequeue().uid);
			}
			assertTrue(queue.isEmpty());
		} finally {
			queue.finishAll();
		}
	}

	static Field field(final Class<?> clazz, final String name) throws ReflectiveOperationException {
		final Field field = clazz.getDeclaredField(name);
		field.setAccessible(true);
		return field;
	}

	interface Factory {
		IStateQueue create(String dir) throws IOException;

		Object writer(IStateQueue queue) throws ReflectiveOperationException;
	}

	/**
	 * A state that a queue writes and reads back with its uid, as a new object
	 * for every read.
	 */
	@SuppressWarnings("serial")
	static final class Numbered extends DummyTLCState {
		Numbered(final long uid) {
			super(uid);
			this.uid = uid;
		}

		@Override
		public TLCState createEmpty() {
			return new Numbered(0L);
		}
	}
}
