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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;

import org.junit.Test;

import tlc2.output.EC;
import tlc2.util.BitVector;
import tlc2.util.LongVec;
import tlc2.util.statistics.FixedSizedBucketStatistics;
import tlc2.util.statistics.IBucketStatistics;
import util.Assert.TLCRuntimeException;

public class TableauDiskGraphTest extends DiskGraphTest {

	private static final IBucketStatistics GRAPH_STATS = new FixedSizedBucketStatistics("Test Dummy", 16);
	private static final int NUMBER_OF_SOLUTIONS = 1;
	private static final int NUMBER_OF_ACTIONS = 0;
	private static final BitVector NO_ACTIONS = null;
	
	
	
	/* (non-Javadoc)
	 * @see tlc2.tool.liveness.DiskGraphTest#getDiskGraph(java.lang.String)
	 */
	protected AbstractDiskGraph getDiskGraph(final String metadir) throws IOException {
		return new TableauDiskGraph(metadir, NUMBER_OF_SOLUTIONS, GRAPH_STATS);
	}
	
	@Override
	protected int getTableauIndex() {
		return 0;
	}

	/* 
	 * Tests that the path is correctly reconstructed when a node's predecessors
	 * have an identical fingerprint but different tableau indices.
	 * 
	 *                  +------+                          
	 *	+-------+       |      |                          
	 *	|       |       |second+---------+                
	 *	| init  +-----> |0     |         |                
	 *	|       |       +------+         ^                
	 *	+-------+       +------+     +---+--+     +------+
	 *	                |(init)|     |      |     |      |
	 *	                |second+----->third +----->final |
	 *	+-------+       |1     |     |      |     |      |
	 *	|       |       +------+     +---+--+     +------+
	 *	| init  |       +------+         ^                
	 *	|       +-----> |      |         |                
	 *	+-------+       |second+---------+                
	 *	                |2     |                          
	 *	                +------+                           
	 *
	 */
	@Test
	public void testGetShortestPath() throws IOException {
		final AbstractDiskGraph dg = getDiskGraph();

		long initState = 1L;
		int initTableauIdx = 0;
		
		long secondState = 2L;
		// Its tableau indices range from 0 to 2. Tableau idx
		// 1 is an init state too.

		long thirdState = 3L;
		int thirdTableauIdx = 0;
				
		long finalState = 4L;
		int finalTableauIdx = 0;
		
		// init#1
		dg.addInitNode(initState, initTableauIdx);
		// second#1
		dg.addInitNode(secondState, 1);
		
		// Init#1
		GraphNode node = new GraphNode(initState, initTableauIdx);
		node.addTransition(secondState, 0, NUMBER_OF_SOLUTIONS, NUMBER_OF_ACTIONS, NO_ACTIONS,
				NUMBER_OF_ACTIONS, 1);
		node.addTransition(secondState, 2, NUMBER_OF_SOLUTIONS, NUMBER_OF_ACTIONS, NO_ACTIONS,
				NUMBER_OF_ACTIONS, 1);
		dg.addNode(node);
		
		// second#0
		node = new GraphNode(secondState, 0);
		node.addTransition(thirdState, thirdTableauIdx, NUMBER_OF_SOLUTIONS, NUMBER_OF_ACTIONS, NO_ACTIONS,
				NUMBER_OF_ACTIONS, 1);
		dg.addNode(node);
		// second#1
		node = new GraphNode(secondState, 1);
		node.addTransition(thirdState, thirdTableauIdx, NUMBER_OF_SOLUTIONS, NUMBER_OF_ACTIONS, NO_ACTIONS,
				NUMBER_OF_ACTIONS, 1);
		dg.addNode(node);
		// second#2
		node = new GraphNode(secondState, 2);
		node.addTransition(thirdState, thirdTableauIdx, NUMBER_OF_SOLUTIONS, NUMBER_OF_ACTIONS, NO_ACTIONS,
				NUMBER_OF_ACTIONS, 1);
		dg.addNode(node);
		
		// third#0
		node = new GraphNode(thirdState, thirdTableauIdx);
		node.addTransition(finalState, finalTableauIdx, NUMBER_OF_SOLUTIONS, NUMBER_OF_ACTIONS, NO_ACTIONS,
				NUMBER_OF_ACTIONS, 1);
		dg.addNode(node);
		
		// final#0
		node = new GraphNode(finalState, finalTableauIdx);
		dg.addNode(node);
		
		dg.createCache();
		final LongVec path = dg.getPath(finalState, finalTableauIdx);
		dg.destroyCache();
		
		// It is important that it finds the shortest path.
		assertEquals(3, path.size());
		assertEquals(finalState, path.elementAt(0));
		assertEquals(thirdState, path.elementAt(1));
		assertEquals(secondState, path.elementAt(2));
	}

	/*
	 *                       +---------+                        
	 *	                     |         |                        
	 *	     +--------------->  second +------------------+     
	 *	     |               |         |                  |     
	 *	     |               +---------+                  |     
	 *	     |                                            |     
	 *	+----+---+                                   +----v----+
	 *	|        |                                   |         |
	 *	| init   |                                   | final   |
	 *	|        |                                   |         |
	 *	+----+---+                                   +----+----+
	 *	     |                                            ^     
	 *	     |                +---------+                 |     
	 *	     |                |         |                 |     
	 *	     +---------------->  third  +-----------------+     
	 *	                      |         |                       
	 *	                      +---------+                        
 	 *
	 * (Drawn with http://asciiflow.com/)
	 */
	@Test
	public void testUnifyingNodeInPath() throws IOException {
		final AbstractDiskGraph dg = getDiskGraph();

		long initState = 1L;
		int initTableauIdx = 0;
		
		long secondState = 2L;
		int secondTableauIdx = 0;

		long thirdState = 3L;
		int thirdTableauIdx = 0;
				
		long finalState = 4L;
		int finalTableauIdx = 0;
		
		// Init
		dg.addInitNode(initState, initTableauIdx);
		
		// Init
		GraphNode node = new GraphNode(initState, initTableauIdx);
		
		/*
		 * The *order* in which the transitions are added to the init node define,
		 * which one of the two possible pathes is later found. Since we add
		 * the second state first, the path will be final -> second -> init
		 */
		node.addTransition(secondState, secondTableauIdx, NUMBER_OF_SOLUTIONS, NUMBER_OF_ACTIONS, NO_ACTIONS,
				NUMBER_OF_ACTIONS, 1);
		node.addTransition(thirdState, thirdTableauIdx, NUMBER_OF_SOLUTIONS, NUMBER_OF_ACTIONS, NO_ACTIONS,
				NUMBER_OF_ACTIONS, 1);
		
		dg.addNode(node);
		
		// second
		node = new GraphNode(secondState, secondTableauIdx);
		node.addTransition(finalState, finalTableauIdx, NUMBER_OF_SOLUTIONS, NUMBER_OF_ACTIONS, NO_ACTIONS,
				NUMBER_OF_ACTIONS, 1);
		dg.addNode(node);
		
		// third
		node = new GraphNode(thirdState, thirdTableauIdx);
		node.addTransition(finalState, finalTableauIdx, NUMBER_OF_SOLUTIONS, NUMBER_OF_ACTIONS, NO_ACTIONS,
				NUMBER_OF_ACTIONS, 1);
		dg.addNode(node);
		
		// final
		node = new GraphNode(finalState, finalTableauIdx);
		dg.addNode(node);
		
		dg.createCache();
		final LongVec path = dg.getPath(finalState, finalTableauIdx);
		dg.destroyCache();
		
		// There are now two path with identical length:
		// init -> second -> final & init -> third -> final
		// and both are correct path.
		assertEquals(3, path.size());
		assertEquals(finalState, path.elementAt(0));
		assertEquals(secondState, path.elementAt(1));
		assertEquals(initState, path.elementAt(2));
	}

	/*
	 * Similar to testUnifiyingNodeInPath except that the upper path has one
	 * extra node. This should mean that the search returns init -> third ->
	 * final because it is shorter regardless of second being added as a
	 * transition first.
	 *
	 *              +---------+       +---------+                        
	 *	            |         |       |         |                        
	 *	     +------>  frob   +------->  second +---------+     
	 *	     |      |         |       |         |         |     
	 *	     |      +---------+       +---------+         |     
	 *	     |                                            |     
	 *	+----+---+                                   +----v----+
	 *	|        |                                   |         |
	 *	| init   |                                   | final   |
	 *	|        |                                   |         |
	 *	+----+---+                                   +----+----+
	 *	     |                                            ^     
	 *	     |                +---------+                 |     
	 *	     |                |         |                 |     
	 *	     +---------------->  third  +-----------------+     
	 *	                      |         |                       
	 *	                      +---------+                        
	 */
	@Test
	public void testUnifyingNodeShortestPath() throws IOException {
		final AbstractDiskGraph dg = getDiskGraph();

		long initState = 1L;
		int initTableauIdx = 0;
		
		long frob = 5;
		int frobTableauIdx = 0;
		
		long secondState = 2L;
		int secondTableauIdx = 0;

		long thirdState = 3L;
		int thirdTableauIdx = 0;
				
		long finalState = 4L;
		int finalTableauIdx = 0;
		
		// Init
		dg.addInitNode(initState, initTableauIdx);
		
		// Init
		GraphNode node = new GraphNode(initState, initTableauIdx);
		
		/*
		 * The *order* in which the transitions are added to the init node define,
		 * which one of the two possible pathes is later found. Since we add
		 * the second state first, the path will be final -> second -> init
		 */
		node.addTransition(frob, frobTableauIdx, NUMBER_OF_SOLUTIONS, NUMBER_OF_ACTIONS, NO_ACTIONS,
				NUMBER_OF_ACTIONS, 1);
		node.addTransition(thirdState, thirdTableauIdx, NUMBER_OF_SOLUTIONS, NUMBER_OF_ACTIONS, NO_ACTIONS,
				NUMBER_OF_ACTIONS, 1);
		
		dg.addNode(node);
		
		// frob
		node = new GraphNode(frob, frobTableauIdx);
		node.addTransition(secondState, secondTableauIdx, NUMBER_OF_SOLUTIONS, NUMBER_OF_ACTIONS, NO_ACTIONS,
				NUMBER_OF_ACTIONS, 1);
		dg.addNode(node);
		
		
		// second
		node = new GraphNode(secondState, secondTableauIdx);
		node.addTransition(finalState, finalTableauIdx, NUMBER_OF_SOLUTIONS, NUMBER_OF_ACTIONS, NO_ACTIONS,
				NUMBER_OF_ACTIONS, 1);
		dg.addNode(node);
		
		// third
		node = new GraphNode(thirdState, thirdTableauIdx);
		node.addTransition(finalState, finalTableauIdx, NUMBER_OF_SOLUTIONS, NUMBER_OF_ACTIONS, NO_ACTIONS,
				NUMBER_OF_ACTIONS, 1);
		dg.addNode(node);
		
		// final
		node = new GraphNode(finalState, finalTableauIdx);
		dg.addNode(node);
		
		dg.createCache();
		final LongVec path = dg.getPath(finalState, finalTableauIdx);
		dg.destroyCache();
		
		// There are now two path with identical length:
		// init -> second -> final & init -> third -> final
		// and both are correct path.
		assertEquals(3, path.size());
		assertEquals(finalState, path.elementAt(0));
		assertEquals(thirdState, path.elementAt(1));
		assertEquals(initState, path.elementAt(2));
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
	 * The specialty here is that there are *two* init nodes and one them has *no* successors.
	 * 
	 * @see Bug #293 in general/bugzilla/index.html
	 */
	@Test
	public void testPathWithTwoInitNodesWithTableau() throws IOException {
		final AbstractDiskGraph dg = getDiskGraph();

		long noSuccessorInitState = 1L;

		long regularInitState = 2L;
		
		long finalState = 3L;

		// Init
		dg.addInitNode(noSuccessorInitState, 0);
		
		/*
		 * Intentionally *NOT* adding the init via dg.addNode(init)
		 */
		
		// second init (this one gets added via addNode
		dg.addInitNode(regularInitState, 0);
		GraphNode node = new GraphNode(regularInitState, 0);
		node.addTransition(finalState, 0, NUMBER_OF_SOLUTIONS, NUMBER_OF_ACTIONS, NO_ACTIONS,
				NUMBER_OF_ACTIONS, 0);
		dg.addNode(node);
		
		// final
		node = new GraphNode(finalState, 0);
		dg.addNode(node);
		
		dg.createCache();
		LongVec path = dg.getPath(finalState, 0);
		dg.destroyCache();
		
		assertEquals(2, path.size());
		assertEquals(finalState, path.elementAt(0));
		assertEquals(regularInitState, path.elementAt(1));
		
		// Make sure it also returns a path if init is searched
		dg.createCache();
		path = dg.getPath(noSuccessorInitState, 0);
		dg.destroyCache();

		assertEquals(1, path.size());
		assertEquals(noSuccessorInitState, path.elementAt(0));
	}
	
	/*
	 * Test that getPath returns the correct init state if the graph contains
	 * multiple initial states with the same fingerprint but different tableau idxs.
	 */
	@Test
	public void testGetPathWithTwoInits() throws IOException {
		final AbstractDiskGraph dg = getDiskGraph();
		
		final long fingerprint = 1L;
		
		dg.addInitNode(fingerprint, 0);
		dg.addInitNode(fingerprint, 1);
		
		try {
			// Requesting path to node with tidx 2 is supposed to fail when no
			// such node is in the graph.
			dg.createCache();
			dg.getPath(fingerprint, 2);
			dg.destroyCache();
		} catch (RuntimeException e) {
			// Now that it has been added, it should be found.
			dg.addInitNode(fingerprint, 2);
			
			dg.createCache();
			LongVec path = dg.getPath(fingerprint, 2);
			dg.destroyCache();
			
			assertEquals(1, path.size());
			assertEquals(fingerprint, path.elementAt(0));
			return;
		}
		fail("Returned path to non-existing node");
	}
	
	/*
	 * Test how an initial node transitions through the done state
	 */
	@Test
	public void testNodeSetDone() throws IOException {
		final TableauDiskGraph dg = (TableauDiskGraph) getDiskGraph();
		final long fingerprint = 1L;

		// Adding as init leaves the node in the undone state
		dg.addInitNode(fingerprint, 0);
		assertFalse(dg.isDone(fingerprint));

		// Adding it with addNextState changes the done state to being done.
		GraphNode node = new GraphNode(fingerprint, 0);
		node.addTransition(fingerprint, 1, NUMBER_OF_SOLUTIONS, NUMBER_OF_ACTIONS, NO_ACTIONS,
				NUMBER_OF_ACTIONS, 0);
		dg.addNode(node);

		// It is done now
		assertTrue(dg.isDone(fingerprint));
	}
	
	/*
	 * Tests a path where both states have an identical fingerprint and only
	 * differ in the tableau idx.
	 */
	@Test
	public void testGetPathWithTwoNodesWithSameFingerprint() throws IOException {
		final AbstractDiskGraph dg = getDiskGraph();

		final long fingerprint = 1L;

		// first
		dg.addInitNode(fingerprint, 0);
		GraphNode node = new GraphNode(fingerprint, 0);
		node.addTransition(fingerprint, 1, NUMBER_OF_SOLUTIONS, NUMBER_OF_ACTIONS, NO_ACTIONS,
				NUMBER_OF_ACTIONS, 0);
		dg.addNode(node);
		
		// second
		node = new GraphNode(fingerprint, 1);
		dg.addNode(node);

		
		dg.createCache();
		final LongVec path = dg.getPath(fingerprint, 1);
		dg.destroyCache();

		assertEquals(2, path.size());
		assertEquals(fingerprint, path.elementAt(0));
		assertEquals(fingerprint, path.elementAt(1));
	}
	
	/*
	 * Test that it is possible to "update" a GraphNode's outgoing transitions.
	 */
	@Test
	public void testLookupExistingNodeWithTidx() throws IOException {
		final TableauDiskGraph dg = (TableauDiskGraph) getDiskGraph();
		
		GraphNode node = dg.getNode(1L, 1);
		assertEquals(0, node.succSize());
		dg.addNode(node);
		
		// Cause the DiskGraph to be read from disk
		dg.makeNodePtrTbl();
		
		node = dg.getNode(1L, 1);
		dg.addNode(node);
		assertEquals(0, node.succSize());
		
		node.addTransition(2, 2, NUMBER_OF_SOLUTIONS, NUMBER_OF_ACTIONS, NO_ACTIONS,
				NUMBER_OF_ACTIONS, 0);
		dg.addNode(node);
		assertEquals(1, node.succSize());
		assertTrue(node.transExists(2, 2));
		
		dg.makeNodePtrTbl();
		
		node = dg.getNode(1L, 1);
		assertEquals(1, node.succSize());

		node.addTransition(3, 3, NUMBER_OF_SOLUTIONS, NUMBER_OF_ACTIONS, NO_ACTIONS,
				NUMBER_OF_ACTIONS, 0);
		dg.addNode(node);
		assertEquals(2, node.succSize());
		assertTrue(node.transExists(2, 2));
		assertTrue(node.transExists(3, 3));
		
		// commit/chkpt
		dg.beginChkpt();
		dg.commitChkpt();
		dg.recover();
		
		node = dg.getNode(1L, 1);
		assertEquals(2, node.succSize());
		assertTrue(node.transExists(2, 2));
		assertTrue(node.transExists(3, 3));
	}

	@Test
	public void testWhatsDoneIsDoneRRS() throws IOException {
		final TableauDiskGraph dg = (TableauDiskGraph) getDiskGraph();
		
		final long fp = 42L;
		final int t = 1;
		final int u = 2;		

		dg.recordNode(fp, t);
		assertFalse(dg.isDone(fp));

		dg.recordNode(fp, u);
		assertFalse(dg.isDone(fp));
		
		dg.setDone(fp);
		assertTrue(dg.isDone(fp));
	}

	@Test
	public void testWhatsDoneIsDoneRSR() throws IOException {
		final TableauDiskGraph dg = (TableauDiskGraph) getDiskGraph();
		
		final long fp = 42L;
		final int t = 1;
		final int u = 2;		

		dg.recordNode(fp, t);
		assertFalse(dg.isDone(fp));
		
		dg.setDone(fp);
		assertTrue(dg.isDone(fp));
		
		dg.recordNode(fp, u);
		assertTrue(dg.isDone(fp));
	}

	@Test
	public void testWhatsDoneIsDoneSRR() throws IOException {
		final TableauDiskGraph dg = (TableauDiskGraph) getDiskGraph();
		
		final long fp = 42L;
		final int t = 1;
		final int u = 2;		
		
		dg.setDone(fp);
		assertTrue(dg.isDone(fp));

		dg.recordNode(fp, t);
		assertTrue(dg.isDone(fp));

		dg.recordNode(fp, u);
		assertTrue(dg.isDone(fp));
	}

	/*
	 * A checkpoint has to hold the part of the node pointer table that the
	 * pointer file does not: the nodes that have been recorded but not been
	 * added yet (the nodes of the states that are still in the state queue),
	 * and the fingerprints that are done without a node. A graph that recovers
	 * without them adds no node for a recorded state when TLC explores it
	 * (TableauLiveChecker#addNextState only creates the nodes it finds in the
	 * table), and does not know that a done state is done.
	 *
	 * Contrary to testLookupExistingNodeWithTidx, the checkpoint is recovered
	 * by a second graph, as in a TLC that starts with -recover: the table of
	 * the graph that wrote the checkpoint still holds what recovery has to
	 * bring back.
	 */
	@Test
	public void testRecoverRecordedNodesAndDoneFingerprints() throws IOException {
		final String metadir = createTempDirectory().getAbsolutePath();

		final long explored = 1L; // done, its node is on disk
		final long queued = 2L; // successor of explored, not done
		final long doneNoNode = 3L; // done, no node recorded
		final long doneNotAdded = 4L; // done, a node recorded but not added
		final long queuedInit = 5L; // an initial state that is not done

		TableauDiskGraph dg = (TableauDiskGraph) getDiskGraph(metadir);
		dg.addInitNode(explored, 0);
		dg.recordNode(explored, 0);
		dg.addInitNode(queuedInit, 0);
		dg.recordNode(queuedInit, 0);

		// What TableauLiveChecker#addNextState does for explored.
		dg.setDone(explored);
		final GraphNode node = dg.getNode(explored, 0);
		node.addTransition(queued, 0, NUMBER_OF_SOLUTIONS, NUMBER_OF_ACTIONS, NO_ACTIONS, NUMBER_OF_ACTIONS, 2);
		dg.recordNode(queued, 0);
		node.addTransition(queued, 1, NUMBER_OF_SOLUTIONS, NUMBER_OF_ACTIONS, NO_ACTIONS, NUMBER_OF_ACTIONS, 1);
		dg.recordNode(queued, 1);
		dg.addNode(node);

		dg.setDone(doneNoNode);

		dg.setDone(doneNotAdded);
		dg.recordNode(doneNotAdded, 0);

		dg.beginChkpt();
		dg.commitChkpt();
		dg.close();

		// What ModelChecker#recover does: the graph takes its initial nodes from
		// the checkpoint.
		dg = (TableauDiskGraph) getDiskGraph(metadir);
		dg.recover();
		assertEquals(4, dg.getInitNodes().size());
		assertEquals(explored, dg.getInitNodes().elementAt(0));
		assertEquals(0L, dg.getInitNodes().elementAt(1));
		assertEquals(queuedInit, dg.getInitNodes().elementAt(2));
		assertEquals(0L, dg.getInitNodes().elementAt(3));

		assertTrue(dg.isDone(explored));
		assertTrue(dg.getPtr(explored, 0) >= 0);
		final GraphNode recovered = dg.getNode(explored, 0);
		assertEquals(2, recovered.succSize());
		assertTrue(recovered.transExists(queued, 0));
		assertTrue(recovered.transExists(queued, 1));

		// The two nodes of queued are known, and queued is still to be done.
		assertTrue(dg.getPtr(queued, 0) != -1);
		assertTrue(dg.getPtr(queued, 1) != -1);
		assertFalse(dg.isDone(queued));
		// TableauLiveChecker#addNextState gets both nodes to create.
		final int[] nodes = dg.getNodesByLoc(dg.setDone(queued));
		assertEquals(2 + 2 * dg.getElemLength(), nodes.length);
		assertEquals(0, TableauNodePtrTable.getTidx(nodes, 2));
		assertEquals(1, TableauNodePtrTable.getTidx(nodes, 2 + dg.getElemLength()));

		assertTrue(dg.isDone(doneNoNode));

		assertTrue(dg.isDone(doneNotAdded));
		assertTrue(dg.getPtr(doneNotAdded, 0) != -1);

		assertFalse(dg.isDone(queuedInit));
		assertTrue(dg.getPtr(queuedInit, 0) != -1);
	}

	/*
	 * A checkpoint whose part of the table holds a count that writeNodePtrTbl
	 * does not write.
	 */
	@Test
	public void testRefuseUnreadableRecord() throws IOException {
		final File metadir = createTempDirectory();
		final TableauDiskGraph dg = (TableauDiskGraph) getDiskGraph(metadir.getAbsolutePath());
		dg.addNode(new GraphNode(1L, 0));
		addInMemoryRecords(dg);
		dg.beginChkpt();
		dg.commitChkpt();
		dg.close();
		final File chkpt = new File(metadir, "dgraph_" + NUMBER_OF_SOLUTIONS + ".chkpt");
		final byte[] whole = Files.readAllBytes(chkpt.toPath());
		// The count of the first record, after the mark, the version, the two
		// positions and the count of the elements of the initial nodes, of
		// which the graph has none.
		assertEquals(0, ByteBuffer.wrap(whole).getInt(8 + 4 + 8 + 8));
		ByteBuffer.wrap(whole).putInt(8 + 4 + 8 + 8 + 4, -2);
		Files.write(chkpt.toPath(), whole);

		final TableauDiskGraph recovered = (TableauDiskGraph) getDiskGraph(metadir.getAbsolutePath());
		try {
			recovered.recover();
			fail("Recovered from a checkpoint with an unreadable record.");
		} catch (TLCRuntimeException e) {
			assertEquals(EC.TLC_CHECKPOINT_RECOVER_LIVENESS_GRAPH, e.errorCode);
			assertTrue(e.parameters[1], e.parameters[1].contains("a record that this TLC does not write"));
		} finally {
			recovered.close();
		}
	}

	/* (non-Javadoc)
	 * @see tlc2.tool.liveness.DiskGraphTest#addInMemoryRecords(tlc2.tool.liveness.AbstractDiskGraph)
	 */
	@Override
	protected void addInMemoryRecords(final AbstractDiskGraph dg) {
		final TableauDiskGraph tdg = (TableauDiskGraph) dg;
		// A node recorded and not added, as the node of a state on the queue.
		tdg.recordNode(5L, 0);
		// A state done without a node.
		tdg.setDone(6L);
	}

	/* (non-Javadoc)
	 * @see tlc2.tool.liveness.DiskGraphTest#getInMemoryRecordsLength()
	 */
	@Override
	protected int getInMemoryRecordsLength() {
		// The record of 5 with its count, its fingerprint and its one element of
		// a tableau index and a mark, the record of 6 with its count and its
		// fingerprint, and the count that ends the list.
		return (4 + 8 + 4 + 8) + (4 + 8) + 4;
	}

	/* (non-Javadoc)
	 * @see tlc2.tool.liveness.DiskGraphTest#assertRecovered(tlc2.tool.liveness.AbstractDiskGraph)
	 */
	@Override
	protected void assertRecovered(final AbstractDiskGraph dg) throws IOException {
		super.assertRecovered(dg);
		final TableauDiskGraph tdg = (TableauDiskGraph) dg;
		assertTrue(tdg.getPtr(5L, 0) != -1);
		assertFalse(tdg.isDone(5L));
		assertTrue(tdg.isDone(6L));
	}
}
