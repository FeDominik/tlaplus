--------------------- MODULE CheckpointNotCheckpointed ---------------------
EXTENDS Naturals, FiniteSets, TLC, TLCExt

N == 40  \* x counts from 0 to N
M == 4   \* every state but the last has M equal successors
C == 15  \* Generated and Clock read a count only once x exceeds C
D == 20  \* NextLater sets a register only once x has reached D

\* How much TLC computes for a state. It is large only where the test sets
\* the system property, so that it can take a checkpoint while TLC runs (see
\* CheckpointNotCheckpointedTest). Work is no part of a state, so a checkpoint
\* is valid under any value of it.
Work == IF TLCGet("-Dtlc2.tool.CheckpointNotCheckpointedTest.slow") = "true"
        THEN 20000 ELSE 1

VARIABLES x, m

vars == <<x, m>>

Busy == Cardinality({i \in 1..Work : i + x > 0}) = Work

Init == x = 0 /\ m = "none"

Step == \E i \in 1..M : x < N /\ x' = x + 1 /\ m' = m

Done == x = N /\ UNCHANGED vars

Next == Busy /\ (Step \/ Done)

Spec == Init /\ [][Next]_vars

\* Sets register 2 once x has reached D.
NextLater == Next /\ (x < D \/ TLCSet(2, x))

LaterSpec == Init /\ [][NextLater]_vars

\* Sets a named register from the first step on, as the operators of the
\* module _Possible do.
NextNamed == Next /\ TLCSet("s:named", x)

NamedSpec == Init /\ [][NextNamed]_vars

\* Makes a model value at run time, which every later state keeps.
StepModelValue == x < N /\ x' = x + 1 /\ m' = TLCModelValue("made")

NextModelValue == Busy /\ (StepModelValue \/ Done)

ModelValueSpec == Init /\ [][NextModelValue]_vars

\* TLCSet("exit", FALSE) sets no register and ends nothing.
NextExit == Next /\ TLCSet("exit", FALSE)

ExitSpec == Init /\ [][NextExit]_vars

\* Holds. It reads values that a recovery restores.
Restored == /\ TLCGet("level") = x + 1
            /\ TLCGet("distinct") >= x + 1
            /\ TLCGet("queue") >= 0
            /\ TLCGet("config").worker = 1
            /\ TLCGetOrDefault(3, 0) = 0
            /\ TLCGet("-Dtlc2.tool.CheckpointNotCheckpointedTest.unset")
                  = "-Dtlc2.tool.CheckpointNotCheckpointedTest.unset"

\* Holds in a run that was never cut, which by the time it finds a state has
\* generated M states for each state it has explored. A run recovered from a
\* checkpoint counts the states found by then once each, and then M again.
Generated == x <= C \/ TLCGet("generated") > M * (x - 1)

\* Holds and reads TLCGet("spec") once x exceeds C. Under coverage, the record
\* holds the counts of coverage.
SpecRead == x <= C \/ DOMAIN TLCGet("spec") # {}

\* Holds and reads TLCGet("diameter") once x exceeds C.
Diameter == x <= C \/ TLCGet("diameter") >= 0

\* A constraint that holds and reads the clock once x exceeds C.
Clock == x <= C \/ TLCGet("duration") >= 0

\* Holds in a run that was never cut, which generates the initial state, M
\* states for each of the N states before the last, and the last one again.
Counts == TLCGet("stats").generated = M * N + 2
=============================================================================
