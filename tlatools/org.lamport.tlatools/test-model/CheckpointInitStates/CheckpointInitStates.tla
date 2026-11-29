----------------------- MODULE CheckpointInitStates -----------------------
EXTENDS Naturals, FiniteSets

CONSTANTS K,    \* the lanes, 0 to K - 1: a behavior stays in its lane
          N,    \* x counts from 0 to N
          Work  \* how much TLC computes for a state

VARIABLES lane, x, y

vars == <<lane, x, y>>

\* Always TRUE. It only costs time, so that a test can take a checkpoint while
\* TLC explores the initial states (see CheckpointInitStatesTest). Work is no
\* part of a state, so a checkpoint is valid under any value of it.
Busy == Cardinality({i \in 1..Work : i + x > 0}) = Work

Next == /\ Busy
        /\ \/ x < N /\ x' = x + 1 /\ y' = 1 /\ lane' = lane
           \/ x = N /\ UNCHANGED vars

\* The initial states that are no twins: one of each lane, with y = 0.
Init == lane \in 0..(K - 1) /\ x = 0 /\ y = 0

Spec == Init /\ [][Next]_vars /\ WF_vars(Next)

\* The last lane has two initial states, which TLC generates in the order
\* y = 0, y = 1. Under View they have one fingerprint, and the first stands
\* for both.
TwinInit == /\ lane \in 0..(K - 1)
            /\ x = 0
            /\ y \in (IF lane = K - 1 THEN {0, 1} ELSE {0})

TwinSpec == TwinInit /\ [][Next]_vars /\ WF_vars(Next)

View == <<lane, x>>

\* The negation of Never holds from a state with x = 0 and y = 1 on. The
\* initial tableau node that says so is consistent with the second twin only.
\* The first twin is the one TLC explores, so TLC finds no violation.
Never == (x = 0 /\ y = 1) ~> (x > N)

\* Every lane has two initial states with fingerprints of their own, and the
\* constraint excludes those of the last lane.
BothInit == lane \in 0..(K - 1) /\ x = 0 /\ y \in {0, 1}

BothSpec == BothInit /\ [][Next]_vars /\ WF_vars(Next)

Constraint == lane < K - 1

\* Holds.
Reaches == (x = 0 /\ y = 1) ~> (x = N)
=============================================================================
