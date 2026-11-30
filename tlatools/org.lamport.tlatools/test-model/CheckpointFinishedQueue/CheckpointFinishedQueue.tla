---------------------- MODULE CheckpointFinishedQueue ----------------------
EXTENDS Naturals, FiniteSets

CONSTANTS WorkA,  \* how much TLC computes for a state of lane A
          WorkB,  \* and, RepB times, for the initial state of lane B
          RepB,
          Fan     \* the successors of the initial state of lane B

VARIABLES x, y

vars == <<x, y>>

\* Always TRUE. It only costs time.
Busy(n, k) == Cardinality({i \in 1..n : i + k > 0}) = n

BusyB(k) == \A j \in 1..RepB : Busy(WorkB, k + j)

\* Lane A (y = 0) counts x from 0 to 3. Lane B (y = 1) has one initial state,
\* which costs far more than lane A does, and Fan successors.
Init == x = 0 /\ y \in {0, 1}

Next == \/ /\ y = 0 /\ x < 3 /\ Busy(WorkA, x) /\ x' = x + 1 /\ y' = 0
        \/ /\ y = 1 /\ x = 0 /\ BusyB(x) /\ x' \in 1..Fan /\ y' = 1
        \/ /\ y = 1 /\ x > 0 /\ UNCHANGED vars

\* Violated in lane A at x = 3, while the worker of lane B still computes the
\* successors of its initial state, which it enqueues once TLC has finished.
Inv == ~(y = 0 /\ x = 3)
=============================================================================
