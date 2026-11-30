----------------------- MODULE CheckpointInitDistinct -----------------------
EXTENDS Naturals, FiniteSets, TLC

CONSTANTS K,    \* the lanes, 0 to K - 1: a behavior stays in its lane
          N,    \* x counts from 0 to N
          Work  \* how much TLC computes for a state

VARIABLES lane, x

vars == <<lane, x>>

\* Always TRUE. It only costs time, so that a test can take a checkpoint while
\* TLC explores the states (see CheckpointInitDistinctTest). Work is no part of
\* a state, so a checkpoint is valid under any value of it.
Busy == Cardinality({i \in 1..Work : i + x > 0}) = Work

Init == lane \in 0..(K - 1) /\ x = 0

Next == /\ Busy
        /\ \/ x < N /\ x' = x + 1 /\ lane' = lane
           \/ x = N /\ UNCHANGED vars

Spec == Init /\ [][Next]_vars /\ WF_vars(Next)

\* Holds of every state of a run that starts: TLC evaluates it on an initial
\* state while it generates the initial states, when it has found fewer than
\* K states. Evaluated on an initial state once TLC has found more states, as
\* a recovered run has, it is FALSE.
Distinct == x = 0 => TLCGet("distinct") <= K

\* Violated by every behavior.
Never == (x = 0) ~> (x > N)
=============================================================================
