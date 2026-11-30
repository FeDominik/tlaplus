/*******************************************************************************
 * Copyright (c) 2015 Microsoft Research. All rights reserved. 
 *
 * The MIT License (MIT)
 * 
 * Permission is hereby granted, free of charge, to any person obtaining a copy 
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell copies
 * of the Software, and to permit persons to whom the Software is furnished to do
 * so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software. 
 * 
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY, FITNESS
 * FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE AUTHORS OR
 * COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY, WHETHER IN
 * AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR IN CONNECTION
 * WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.
 *
 * Contributors:
 *   Markus Alexander Kuppe - initial API and implementation
 ******************************************************************************/

package tlc2.tool.liveness;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.util.Arrays;

import org.junit.Test;

import tlc2.output.EC;
import tlc2.util.BitVector;
import tlc2.util.LongVec;
import tlc2.util.statistics.FixedSizedBucketStatistics;
import tlc2.util.statistics.IBucketStatistics;
import util.Assert.TLCRuntimeException;

public class DiskGraphTest {

	private static final IBucketStatistics GRAPH_STATS = new FixedSizedBucketStatistics("Test Dummy", 16);
	private static final int NUMBER_OF_SOLUTIONS = 1;
	private static final int NUMBER_OF_ACTIONS = 0;
	private static final BitVector NO_ACTIONS = null;
	
	protected AbstractDiskGraph getDiskGraph() throws IOException {
		// Have to use dedicated folder for each test. Otherwise tests interfere
		// with each other (e.g. test A reads the disk file of test B)
		return getDiskGraph(createTempDirectory().getAbsolutePath());
	}

	protected AbstractDiskGraph getDiskGraph(final String metadir) throws IOException {
		return new DiskGraph(metadir, NUMBER_OF_SOLUTIONS, GRAPH_STATS);
	}
	
	protected int getTableauIndex() {
		return -1;
	}

	protected File createTempDirectory() throws IOException {
		final File temp;
		temp = File.createTempFile("temp", Long.toString(System.nanoTime()));
		if (!(temp.delete())) {
			throw new IOException("Could not delete temp file: " + temp.getAbsolutePath());
		}
		if (!(temp.mkdir())) {
			throw new IOException("Could not create temp directory: " + temp.getAbsolutePath());
		}
		return temp;
	}
	
	// No init node makes DiskGraph#getPath never break from the while loop
	@Test
	public void testGetPathWithoutInitNoTableau() throws IOException {
		final AbstractDiskGraph dg = getDiskGraph();
		final int tidx = getTableauIndex();
		dg.addNode(new GraphNode(1L, tidx));
		dg.createCache();
		try {
			dg.getPath(1L, -1);
		} catch (RuntimeException e) {
			return;
		}
		fail("getPath() without init nodes has to throw a RuntimeException");
	}

	// Create a linear minimal graph (2 nodes) and check if the graph is
	// returned by getPath afterwards.
	@Test
	public void testGetMinimalPathWithoutTableau() throws IOException {
		final AbstractDiskGraph dg = getDiskGraph();
		final int tidx = getTableauIndex();

		final long initFP = 1L;
		final long successorFP = 2L;
		
		// Init node
		dg.addInitNode(1L, tidx);

		// Successor node
		dg.addNode(new GraphNode(successorFP, tidx));
		
		// Create relationship between init and successor
		final GraphNode node = new GraphNode(initFP, tidx);
		node.addTransition(successorFP, tidx, NUMBER_OF_SOLUTIONS, NUMBER_OF_ACTIONS, NO_ACTIONS, NUMBER_OF_ACTIONS, 0);
		dg.addNode(node);

		// Can only lookup/get a node, if there is a cache
		dg.createCache();
		final LongVec path = dg.getPath(successorFP, tidx);
		dg.destroyCache();

		assertFalse("Length or path returned is too short", path.size() < 2);
		assertFalse("Length or path returned is too long", path.size() > 2);
	}
	
	/*
	 * +----------+                   
	 * |          |                   
	 * | init     |                   
	 * |          |                   
	 * |          |                   
	 * +----------+                   
	 *                                
	 * +----------+       +----------+
	 * |          |       |          |
	 * | second   +------->  final   |
	 * | init     |       |          |
	 * |          |       |          |
	 * +----------+       +----------+
	 * 
	 * The specialty here is that there are *two* init nodes and one of them has *no* successors.
	 * 
	 * @see Bug #293 in general/bugzilla/index.html
	 */
	@Test
	public void testPathWithTwoInitNodes() throws IOException {
		final AbstractDiskGraph dg = getDiskGraph();
		final int tidx = getTableauIndex();

		long noSuccessorInitState = 1L;

		long regularInitState = 2L;
		
		long finalState = 3L;

		// Init
		dg.addInitNode(noSuccessorInitState, tidx);
		
		/*
		 * Intentionally *NOT* adding the init via dg.addNode(init)
		 */
		
		// second init (this one gets added via addNode
		dg.addInitNode(regularInitState, tidx);
		GraphNode node = new GraphNode(regularInitState, tidx);
		node.addTransition(finalState, tidx, NUMBER_OF_SOLUTIONS, NUMBER_OF_ACTIONS, NO_ACTIONS,
				NUMBER_OF_ACTIONS, 0);
		dg.addNode(node);
		
		// final
		node = new GraphNode(finalState, tidx);
		dg.addNode(node);
		
		dg.createCache();
		LongVec path = dg.getPath(finalState, tidx);
		dg.destroyCache();
		
		assertEquals(2, path.size());
		assertEquals(finalState, path.elementAt(0));
		assertEquals(regularInitState, path.elementAt(1));

		// Make sure it also returns a path if init is searched
		dg.createCache();
		path = dg.getPath(noSuccessorInitState, tidx);
		dg.destroyCache();

		assertEquals(1, path.size());
		assertEquals(noSuccessorInitState, path.elementAt(0));
	}
	
	/*
	 * Make sure the same logical node isn't counted twice.
	 */
	@Test
	public void testAddSameGraphNodeTwice() throws IOException {
		final AbstractDiskGraph dg = getDiskGraph();
		dg.addNode(new GraphNode(1L, 1));
		dg.addNode(new GraphNode(1L, 1));
		assertEquals(1, dg.size());
	}
	
	
	/*
	 * Test that it is possible to "update" a GraphNode's outgoing transitions.
	 */
	@Test
	public void testLookupExistingNode() throws IOException {
		final AbstractDiskGraph dg = getDiskGraph();
		final int tidx = getTableauIndex();
		
		GraphNode node = dg.getNode(1L, tidx);
		assertEquals(0, node.succSize());
		dg.addNode(node);
		
		// Cause the DiskGraph to be read from disk
		dg.makeNodePtrTbl();
		
		node = dg.getNode(1L, tidx);
		dg.addNode(node);
		assertEquals(0, node.succSize());
		
		node.addTransition(2, tidx, NUMBER_OF_SOLUTIONS, NUMBER_OF_ACTIONS, NO_ACTIONS,
				NUMBER_OF_ACTIONS, 0);
		dg.addNode(node);
		assertEquals(1, node.succSize());
		assertTrue(node.transExists(2, tidx));
		
		dg.makeNodePtrTbl();
		
		node = dg.getNode(1L, tidx);
		assertEquals(1, node.succSize());

		node.addTransition(3, tidx, NUMBER_OF_SOLUTIONS, NUMBER_OF_ACTIONS, NO_ACTIONS,
				NUMBER_OF_ACTIONS, 0);
		dg.addNode(node);
		assertEquals(2, node.succSize());
		assertTrue(node.transExists(2, tidx));
		assertTrue(node.transExists(3, tidx));
		
		// commit/chkpt
		dg.beginChkpt();
		dg.commitChkpt();
		dg.recover();
		
		node = dg.getNode(1L, tidx);
		assertEquals(2, node.succSize());
		assertTrue(node.transExists(2, tidx));
		assertTrue(node.transExists(3, tidx));
	}
	
	/*
	 * Test that adding a GraphNode twice (same fingerprint & tableau idx) but
	 * with different successors afterwards yields the union of the successors.
	 */
	@Test
	public void testAddSameGraphNodeTwiceCorrectSuccessors() throws IOException {
		final AbstractDiskGraph dg = getDiskGraph();
		final int tidx = getTableauIndex();
		
		// Add a graphnode to DiskGraph with a single transition
		final GraphNode graphNode = dg.getNode(1, tidx);
		graphNode.addTransition(2, tidx, NUMBER_OF_SOLUTIONS, NUMBER_OF_ACTIONS, NO_ACTIONS,
				NUMBER_OF_ACTIONS, 0);
		long firstPtr = dg.addNode(graphNode);
		
		// Update the same graph node with another transition
		final GraphNode graphNodeSecondInstance = dg.getNode(1, tidx);
		graphNodeSecondInstance.addTransition(3, tidx, NUMBER_OF_SOLUTIONS, NUMBER_OF_ACTIONS, NO_ACTIONS,
				NUMBER_OF_ACTIONS, 0);
		long secondPtr = dg.addNode(graphNodeSecondInstance);
		
		assertEquals(1, dg.size());
		
		assertNotSame(firstPtr, secondPtr);
		assertEquals(secondPtr, dg.getLink(1, tidx));

		final GraphNode node = dg.getNode(1, tidx);
		assertEquals(2, node.succSize());
		assertTrue(node.transExists(2, tidx));
		assertTrue(node.transExists(3, tidx));
		
		dg.makeNodePtrTbl();
		dg.createCache();
		final long ptr = dg.getLink(1, tidx);
		final GraphNode n = dg.getNode(1, tidx, ptr);
		assertEquals(2, n.succSize());
		assertTrue(n.transExists(2, tidx));
		assertTrue(n.transExists(3, tidx));
	}
	
	/*
	 * Test to verify that getPath does not throw an ArrayIndexOutOfBounds due
	 * to nextLoc being -1. This used to happen intermittently when liveness
	 * checking runs periodically on an incomplete state/behavior graph, a
	 * liveness violation is found and the path of the error trace gets explored.
	 */
	@Test
	public void testGetPathPartialGraph() throws IOException {
		final AbstractDiskGraph dg = getDiskGraph();
		final int tidx = getTableauIndex();
		
		final long initState = 2L;
		final long danglingState = 3L;

		// Init
		dg.addInitNode(initState, tidx);
		final GraphNode node = new GraphNode(initState, tidx);
		node.addTransition(danglingState, tidx, NUMBER_OF_SOLUTIONS, NUMBER_OF_ACTIONS, NO_ACTIONS,
				NUMBER_OF_ACTIONS, 0);
		dg.addNode(node);

		/*
		 * The dangling state does not get added on purpose to simulate a
		 * partial graph.
		 */
	
		// Now get the path to some non-existing state (to explore all states in
		// the graph)
		dg.createCache();
		try {
			dg.getPath(5L, tidx);
		} catch (ArrayIndexOutOfBoundsException e) {
			fail(e.getMessage());
		} catch (RuntimeException e) {
			// Make sure it is the correct RuntimeException
			assertEquals("Couldn't re-create liveness trace (path) starting at: 5 and tidx: " + tidx, e.getMessage());
		}
	}

	/*
	 * TLC keeps adding nodes after it has written a checkpoint. If it does
	 * not get to the next checkpoint, the graph's files end with nodes that
	 * are not part of the last checkpoint. Recovery has to discard them
	 * because makeNodePtrTbl(), with which a liveness check starts, reads the
	 * pointer file up to its end.
	 */
	@Test
	public void testRecoverDiscardsNodesAddedAfterCheckpoint() throws IOException {
		final String metadir = createTempDirectory().getAbsolutePath();
		final int tidx = getTableauIndex();

		AbstractDiskGraph dg = getDiskGraph(metadir);
		dg.addNode(new GraphNode(1L, tidx));
		dg.beginChkpt();
		dg.commitChkpt();
		final long sizeAtCheckpoint = dg.getSizeOnDisk();
		dg.addNode(new GraphNode(2L, tidx));
		dg.close();

		// A second graph recovers the checkpoint, as in a TLC that starts
		// with -recover.
		dg = getDiskGraph(metadir);
		dg.recover();
		assertEquals(sizeAtCheckpoint, dg.getSizeOnDisk());
		// The graph has no initial node, and neither has its checkpoint.
		assertEquals(0, dg.getInitNodes().size());

		dg.makeNodePtrTbl();
		assertTrue(dg.getPtr(1L, tidx) >= 0);
		assertEquals(-1L, dg.getPtr(2L, tidx));
	}

	/*
	 * The checkpoint of a graph is the mark and the version of its format, the
	 * positions of the graph's two files, the initial nodes as the number of
	 * their elements and the elements, the part of the node-pointer table that
	 * is in memory only, and the end mark. A whole checkpoint recovers.
	 */
	@Test
	public void testRecoverWholeCheckpoint() throws IOException {
		final File metadir = writeCheckpoint();
		final byte[] whole = Files.readAllBytes(chkptFile(metadir).toPath());
		final DataInputStream dis = new DataInputStream(new ByteArrayInputStream(whole));
		assertEquals(AbstractDiskGraph.CHKPT_MARK, dis.readLong());
		assertEquals(AbstractDiskGraph.CHKPT_VERSION, dis.readInt());
		final long nodeRAFPos = dis.readLong();
		final long nodePtrRAFPos = dis.readLong();
		final long[] initNodes = getCheckpointedInitNodes();
		assertEquals(initNodes.length, dis.readInt());
		for (int i = 0; i < initNodes.length; i++) {
			assertEquals(initNodes[i], dis.readLong());
		}
		assertEquals(AbstractDiskGraph.CHKPT_END_MARK,
				new DataInputStream(new ByteArrayInputStream(whole, whole.length - 8, 8)).readLong());
		assertEquals(getInMemoryRecordsLength(), whole.length - INIT_NODES_OFFSET - 4 - 8 * initNodes.length - 8);
		assertTrue(nodeRAFPos < nodeFile(metadir).length());
		assertTrue(nodePtrRAFPos < ptrFile(metadir).length());

		final AbstractDiskGraph dg = getDiskGraph(metadir.getAbsolutePath());
		dg.recover();
		assertEquals(nodeRAFPos, nodeFile(metadir).length());
		assertEquals(nodePtrRAFPos, ptrFile(metadir).length());
		assertRecovered(dg);
		dg.close();
	}

	/*
	 * A recovered graph holds the initial nodes of the graph that wrote the
	 * checkpoint, in their order, and no others: TLC does not generate the
	 * initial states again when it recovers.
	 */
	@Test
	public void testRecoverInitNodes() throws IOException {
		final File metadir = writeCheckpoint();
		final AbstractDiskGraph dg = getDiskGraph(metadir.getAbsolutePath());
		assertEquals(0, dg.getInitNodes().size());
		dg.recover();
		assertArrayEquals(getCheckpointedInitNodes(), toArray(dg.getInitNodes()));
		dg.close();
	}

	/*
	 * A graph that holds initial nodes before it recovers has been given them
	 * by a TLC that still generates the initial states at a recovery. The
	 * recovery throws rather than add the checkpoint's beside them.
	 */
	@Test
	public void testRecoverIntoGraphWithInitNodes() throws IOException {
		final File metadir = writeCheckpoint();
		final AbstractDiskGraph dg = getDiskGraph(metadir.getAbsolutePath());
		dg.addInitNode(1L, getTableauIndex());
		try {
			dg.recover();
			fail("Recovered the initial nodes into a graph that holds one.");
		} catch (IllegalStateException e) {
			assertTrue(e.getMessage(), e.getMessage().contains(chkptFile(metadir).getName()));
		} finally {
			dg.close();
		}
	}

	/*
	 * A checkpoint cut short, as a machine that stops without a shutdown can
	 * leave it, is refused at every length, and its refusal leaves the graph's
	 * files as they are. Cut behind its positions, a checkpoint of the format
	 * before the mark read as one without the part of the table that is in
	 * memory only.
	 */
	@Test
	public void testRefuseCheckpointCutShort() throws IOException {
		final File metadir = writeCheckpoint();
		final byte[] whole = Files.readAllBytes(chkptFile(metadir).toPath());
		for (int length = 0; length < whole.length; length++) {
			Files.write(chkptFile(metadir).toPath(), Arrays.copyOf(whole, length));
			assertRefused(metadir, "cut short");
		}
		Files.write(chkptFile(metadir).toPath(), whole);
		final AbstractDiskGraph dg = getDiskGraph(metadir.getAbsolutePath());
		dg.recover();
		assertRecovered(dg);
		dg.close();
	}

	/*
	 * A file of zeros, which a machine that stops without a shutdown can leave,
	 * lacks the mark. Without it, the file would read as positions 0, at which
	 * the recovery would cut both of the graph's files.
	 */
	@Test
	public void testRefuseZeroedCheckpoint() throws IOException {
		final File metadir = writeCheckpoint();
		final int length = (int) chkptFile(metadir).length();
		Files.write(chkptFile(metadir).toPath(), new byte[length]);
		assertRefused(metadir, "lacks the mark");
	}

	/*
	 * A checkpoint of a TLC that writes no mark: the two positions alone, as
	 * TLC wrote them until it wrote the part of the table that is in memory
	 * only, and the positions followed by that part, as it wrote them until it
	 * wrote the marks.
	 */
	@Test
	public void testRefuseCheckpointWithoutMark() throws IOException {
		final File metadir = writeCheckpoint();
		final byte[] whole = Files.readAllBytes(chkptFile(metadir).toPath());
		// The positions.
		Files.write(chkptFile(metadir).toPath(), Arrays.copyOfRange(whole, 8 + 4, INIT_NODES_OFFSET));
		assertRefused(metadir, "lacks the mark");
		// The positions and the part of the table.
		final byte[] version1 = withoutInitNodes(whole);
		Files.write(chkptFile(metadir).toPath(), Arrays.copyOfRange(version1, 8 + 4, version1.length - 8));
		assertRefused(metadir, "lacks the mark");
	}

	@Test
	public void testRefuseCheckpointOfAnotherVersion() throws IOException {
		final File metadir = writeCheckpoint();
		final byte[] whole = Files.readAllBytes(chkptFile(metadir).toPath());
		for (final int version : new int[] { 0, 1, AbstractDiskGraph.CHKPT_VERSION + 1, -1 }) {
			final byte[] other = whole.clone();
			ByteBuffer.wrap(other).putInt(8, version);
			Files.write(chkptFile(metadir).toPath(), other);
			assertRefused(metadir, "version " + version + " of its format");
		}
		// The checkpoint as version 1 of the format wrote it, without the initial
		// nodes.
		final byte[] version1 = withoutInitNodes(whole);
		ByteBuffer.wrap(version1).putInt(8, 1);
		Files.write(chkptFile(metadir).toPath(), version1);
		assertRefused(metadir, "version 1 of its format");
	}

	/*
	 * Graph files cut short behind the positions that the checkpoint holds, as
	 * a machine that stops without a shutdown, or a copy of the checkpoint
	 * directory taken while TLC writes, can leave them. A recovery would fill
	 * the gap with zeros, which read as nodes that the run never added. Files
	 * that end at the positions recover.
	 */
	@Test
	public void testRefuseFilesCutShort() throws IOException {
		for (final boolean nodes : new boolean[] { true, false }) {
			for (final boolean empty : new boolean[] { false, true }) {
				final File metadir = writeCheckpoint();
				final long position = getPositions(metadir)[nodes ? 0 : 1];
				assertTrue(position > 0L);
				// A byte short of the position, or empty.
				setLength(nodes ? nodeFile(metadir) : ptrFile(metadir), empty ? 0L : position - 1L);
				assertRefused(metadir, nodes ? "the node file has been cut short"
						: "the node-pointer file has been cut short");
			}
		}
		final File metadir = writeCheckpoint();
		final long[] positions = getPositions(metadir);
		setLength(nodeFile(metadir), positions[0]);
		setLength(ptrFile(metadir), positions[1]);
		final AbstractDiskGraph dg = getDiskGraph(metadir.getAbsolutePath());
		dg.recover();
		assertEquals(positions[0], nodeFile(metadir).length());
		assertEquals(positions[1], ptrFile(metadir).length());
		assertRecovered(dg);
		dg.close();
	}

	/*
	 * A checkpoint whose initial nodes are of a number of elements that
	 * beginChkpt does not write: a negative number, or an odd one, since each
	 * node is a fingerprint and a tableau index.
	 */
	@Test
	public void testRefuseUnreadableInitNodes() throws IOException {
		final File metadir = writeCheckpoint();
		final byte[] whole = Files.readAllBytes(chkptFile(metadir).toPath());
		final int count = getCheckpointedInitNodes().length;
		for (final int other : new int[] { -1, -count, Integer.MIN_VALUE, count - 1, count + 1, 1 }) {
			final byte[] bytes = whole.clone();
			ByteBuffer.wrap(bytes).putInt(INIT_NODES_OFFSET, other);
			Files.write(chkptFile(metadir).toPath(), bytes);
			assertRefused(metadir, "a record that this TLC does not write");
		}
		Files.write(chkptFile(metadir).toPath(), whole);
		final AbstractDiskGraph dg = getDiskGraph(metadir.getAbsolutePath());
		dg.recover();
		assertRecovered(dg);
		dg.close();
	}

	/*
	 * Nothing appends to a checkpoint once TLC has written it, so a file that
	 * goes on after its end mark is not one that TLC wrote, such as one whose
	 * end mark lies where a damage has left it.
	 */
	@Test
	public void testRefuseBytesAfterEndMark() throws IOException {
		final File metadir = writeCheckpoint();
		final byte[] whole = Files.readAllBytes(chkptFile(metadir).toPath());
		Files.write(chkptFile(metadir).toPath(), Arrays.copyOf(whole, whole.length + 1));
		assertRefused(metadir, "bytes after the end mark");
		final byte[] twice = Arrays.copyOf(whole, 2 * whole.length);
		System.arraycopy(whole, 0, twice, whole.length, whole.length);
		Files.write(chkptFile(metadir).toPath(), twice);
		assertRefused(metadir, "bytes after the end mark");
	}

	/*
	 * A checkpoint whose end mark is not where the end of the part of the
	 * table puts it.
	 */
	@Test
	public void testRefuseCheckpointWithoutEndMark() throws IOException {
		final File metadir = writeCheckpoint();
		final byte[] whole = Files.readAllBytes(chkptFile(metadir).toPath());
		final byte[] other = whole.clone();
		other[other.length - 1] ^= 1;
		Files.write(chkptFile(metadir).toPath(), other);
		assertRefused(metadir, "does not end with the end mark");
	}

	/**
	 * The offset in a checkpoint of the number of the elements of the initial
	 * nodes: after the mark, the version and the two positions.
	 */
	private static final int INIT_NODES_OFFSET = 8 + 4 + 8 + 8;

	/**
	 * Writes the checkpoint of a graph that holds two nodes, the initial nodes
	 * {@link #getCheckpointedInitNodes()} and the records of
	 * {@link #addInMemoryRecords(AbstractDiskGraph)}, and adds a third node
	 * after the checkpoint, as TLC goes on after a checkpoint.
	 *
	 * @return the directory of the graph
	 */
	private File writeCheckpoint() throws IOException {
		final File metadir = createTempDirectory();
		final int tidx = getTableauIndex();
		final AbstractDiskGraph dg = getDiskGraph(metadir.getAbsolutePath());
		final long[] initNodes = getCheckpointedInitNodes();
		for (int i = 0; i < initNodes.length; i += 2) {
			dg.addInitNode(initNodes[i], (int) initNodes[i + 1]);
		}
		final GraphNode node = new GraphNode(1L, tidx);
		node.addTransition(2L, tidx, NUMBER_OF_SOLUTIONS, NUMBER_OF_ACTIONS, NO_ACTIONS, NUMBER_OF_ACTIONS, 0);
		dg.addNode(node);
		dg.addNode(new GraphNode(2L, tidx));
		addInMemoryRecords(dg);
		dg.beginChkpt();
		dg.commitChkpt();
		dg.addNode(new GraphNode(3L, tidx));
		dg.close();
		return metadir;
	}

	/**
	 * @return the initial nodes of the checkpoint of
	 *         {@link #writeCheckpoint()}, as pairs of a fingerprint and a
	 *         tableau index: the explored state 1, and the state 5, which is
	 *         on the queue
	 */
	private long[] getCheckpointedInitNodes() {
		final int tidx = getTableauIndex();
		return new long[] { 1L, tidx, 5L, tidx };
	}

	/**
	 * @return the given checkpoint of {@link #writeCheckpoint()} without its
	 *         initial nodes, as version 1 of the format wrote it, but of the
	 *         version of this format
	 */
	private byte[] withoutInitNodes(final byte[] whole) {
		final int initNodesLength = 4 + 8 * getCheckpointedInitNodes().length;
		final byte[] bytes = new byte[whole.length - initNodesLength];
		System.arraycopy(whole, 0, bytes, 0, INIT_NODES_OFFSET);
		System.arraycopy(whole, INIT_NODES_OFFSET + initNodesLength, bytes, INIT_NODES_OFFSET,
				bytes.length - INIT_NODES_OFFSET);
		return bytes;
	}

	private static long[] toArray(final LongVec vec) {
		final long[] elements = new long[vec.size()];
		for (int i = 0; i < elements.length; i++) {
			elements[i] = vec.elementAt(i);
		}
		return elements;
	}

	/**
	 * Adds to the graph's node-pointer table the records that are in memory
	 * only. A graph without a tableau has none.
	 */
	protected void addInMemoryRecords(final AbstractDiskGraph dg) {
		// None.
	}

	/**
	 * @return the number of bytes in which a checkpoint holds the records of
	 *         {@link #addInMemoryRecords(AbstractDiskGraph)}
	 */
	protected int getInMemoryRecordsLength() {
		return 0;
	}

	/**
	 * Asserts that the given graph, recovered from the checkpoint of
	 * {@link #writeCheckpoint()}, holds what the checkpoint holds.
	 */
	protected void assertRecovered(final AbstractDiskGraph dg) throws IOException {
		final int tidx = getTableauIndex();
		dg.makeNodePtrTbl();
		assertTrue(dg.getPtr(1L, tidx) >= 0);
		assertTrue(dg.getPtr(2L, tidx) >= 0);
		assertEquals(-1L, dg.getPtr(3L, tidx));
		final GraphNode node = dg.getNode(1L, tidx);
		assertEquals(1, node.succSize());
		assertTrue(node.transExists(2L, tidx));
		assertArrayEquals(getCheckpointedInitNodes(), toArray(dg.getInitNodes()));
	}

	/**
	 * Asserts that a recovery from the checkpoint in the given directory is
	 * refused for the given reason, and that the refusal leaves the graph's files
	 * as they are.
	 */
	private void assertRefused(final File metadir, final String reason) throws IOException {
		final long nodes = nodeFile(metadir).length();
		final long ptrs = ptrFile(metadir).length();
		final AbstractDiskGraph dg = getDiskGraph(metadir.getAbsolutePath());
		try {
			dg.recover();
			fail("Recovered from a checkpoint of " + chkptFile(metadir).length() + " bytes.");
		} catch (TLCRuntimeException e) {
			assertEquals(EC.TLC_CHECKPOINT_RECOVER_LIVENESS_GRAPH, e.errorCode);
			assertEquals(chkptFile(metadir).getAbsolutePath(), e.parameters[0]);
			assertTrue(e.parameters[1], e.parameters[1].contains(reason));
			assertTrue(e.getMessage(), e.getMessage().contains("Start the run over"));
		} finally {
			dg.close();
		}
		assertEquals(nodes, nodeFile(metadir).length());
		assertEquals(ptrs, ptrFile(metadir).length());
	}

	private static File chkptFile(final File metadir) {
		return new File(metadir, "dgraph_" + NUMBER_OF_SOLUTIONS + ".chkpt");
	}

	/**
	 * @return the positions of the node file and of the node-pointer file that
	 *         the checkpoint in the given directory holds
	 */
	private static long[] getPositions(final File metadir) throws IOException {
		final ByteBuffer chkpt = ByteBuffer.wrap(Files.readAllBytes(chkptFile(metadir).toPath()));
		return new long[] { chkpt.getLong(8 + 4), chkpt.getLong(8 + 4 + 8) };
	}

	private static void setLength(final File file, final long length) throws IOException {
		try (RandomAccessFile raf = new RandomAccessFile(file, "rw")) {
			raf.setLength(length);
		}
		assertEquals(length, file.length());
	}

	private static File nodeFile(final File metadir) {
		return new File(metadir, "nodes_" + NUMBER_OF_SOLUTIONS);
	}

	private static File ptrFile(final File metadir) {
		return new File(metadir, "ptrs_" + NUMBER_OF_SOLUTIONS);
	}
}
