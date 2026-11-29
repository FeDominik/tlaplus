------------------ MODULE CheckpointNotCheckpointedAssume ------------------
EXTENDS CheckpointNotCheckpointed

\* A run that recovers from a checkpoint does not evaluate ASSUME.
ASSUME /\ TLCSet(1, 0)
       /\ TLCSet("-Dtlc2.tool.CheckpointNotCheckpointedTest.assumed", TRUE)

\* Holds where ASSUME has set register 1.
Assumed == TLCGet(1) = 0
=============================================================================
