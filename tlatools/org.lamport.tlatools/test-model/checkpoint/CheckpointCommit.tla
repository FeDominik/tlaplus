-------------------------- MODULE CheckpointCommit --------------------------
EXTENDS Naturals, FiniteSets

CONSTANTS N,         \* x counts from 0 to N
          W,         \* every level of the state graph but the first has W + 1 states
          SlowUntil, \* the states with x < SlowUntil cost time
          Work       \* how much TLC computes for a state that costs time

VARIABLES x, y

vars == <<x, y>>

\* Always TRUE. It only costs time, so that a test can take checkpoints while
\* TLC explores the first levels (see CheckpointCommitTest). SlowUntil and Work
\* are no part of a state, so a checkpoint is valid under any value of them.
Busy == \/ x >= SlowUntil
        \/ Cardinality({i \in 1..Work : i + x > 0}) = Work

Init == x = 0 /\ y = 0

Next == /\ Busy
        /\ \/ x < N /\ x' = x + 1 /\ y' \in 0..W
           \/ x = N /\ UNCHANGED vars

Spec == Init /\ [][Next]_vars /\ WF_vars(Next)

\* Violated: x never exceeds N. Every fair counterexample ends stuttering at
\* x = N, in the states that breadth-first search finds last.
Prop == (x = 0) ~> (x > N)
=============================================================================
