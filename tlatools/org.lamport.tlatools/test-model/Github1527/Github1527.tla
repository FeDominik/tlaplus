---------------------------- MODULE Github1527 ----------------------------
EXTENDS Naturals, FiniteSets

CONSTANTS N,     \* x counts from 0 to N
          Work   \* how much TLC computes per state

VARIABLE x

\* Always TRUE. It only costs time, so that TLC writes a checkpoint during
\* the run that creates checkpoint.zip (see Github1527Test).
Busy == Cardinality({i \in 1..Work : i + x > 0}) = Work

Init == x = 0

Next == /\ Busy
        /\ \/ x < N /\ x' = x + 1
           \/ x = N /\ UNCHANGED x

Spec == Init /\ [][Next]_x /\ WF_x(Next)

\* Violated: x never exceeds N. The only fair counterexample ends stuttering
\* at x = N, the state that breadth-first search finds last.
Prop == (x = 0) ~> (x > N)
=============================================================================
