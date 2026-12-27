---- MODULE JxlAnimatedDrawable ----
EXTENDS Naturals

CONSTANTS MaxGen, MaxSeq

VARIABLES
  running,
  shouldRunWhenVisible,
  visible,
  closed,
  gen,
  qFrame,
  waitingForFrame,
  pendingFrame,
  producerFinished,
  activeProducer,
  nextDecodeSeq,
  expectedDisplaySeq,
  tickState,
  pState,
  pGen,
  pFrame,
  pInterrupted,
  frameOrderBroken,
  decodedAfterClose

vars == <<
  running, shouldRunWhenVisible, visible, closed, gen,
  qFrame, waitingForFrame, pendingFrame, producerFinished,
  activeProducer, nextDecodeSeq, expectedDisplaySeq, tickState,
  pState, pGen, pFrame, pInterrupted,
  frameOrderBroken, decodedAfterClose
>>

Producers == {1, 2}

Init ==
  /\ running = FALSE
  /\ shouldRunWhenVisible = FALSE
  /\ visible = TRUE
  /\ closed = FALSE
  /\ gen = 0
  /\ qFrame = 0
  /\ waitingForFrame = FALSE
  /\ pendingFrame = 0
  /\ producerFinished = FALSE
  /\ activeProducer = 0
  /\ nextDecodeSeq = 1
  /\ expectedDisplaySeq = 1
  /\ tickState = "idle"
  /\ pState = [p \in Producers |-> "idle"]
  /\ pGen = [p \in Producers |-> 0]
  /\ pFrame = [p \in Producers |-> 0]
  /\ pInterrupted = [p \in Producers |-> FALSE]
  /\ frameOrderBroken = FALSE
  /\ decodedAfterClose = FALSE

\* start() in JxlAnimatedDrawable.kt (lines 71-81): guards against running, closed, and finished+empty queue.
Start ==
  /\ ~running /\ ~closed /\ ~(producerFinished /\ qFrame = 0)
  /\ gen < MaxGen
  /\ running' = TRUE
  /\ shouldRunWhenVisible' = TRUE
  /\ gen' = gen + 1
  /\ tickState' = "scheduled"
  /\ IF ~producerFinished /\ \E p \in Producers : pState[p] = "idle"
     THEN \E p \in Producers :
            /\ pState[p] = "idle"
            /\ pState' = [pState EXCEPT ![p] = "waiting_slot"]
            /\ pGen' = [pGen EXCEPT ![p] = gen + 1]
            /\ pInterrupted' = [pInterrupted EXCEPT ![p] = FALSE]
     ELSE UNCHANGED <<pState, pGen, pInterrupted>>
  /\ UNCHANGED <<visible, closed, qFrame, waitingForFrame, pendingFrame, producerFinished,
                 activeProducer, nextDecodeSeq, expectedDisplaySeq, pFrame, frameOrderBroken, decodedAfterClose>>

\* stopInternal() called by stop() (lines 111-121): interrupts both latest and active producer thread.
Stop ==
  /\ running
  /\ gen < MaxGen
  /\ running' = FALSE
  /\ shouldRunWhenVisible' = FALSE
  /\ waitingForFrame' = FALSE
  /\ gen' = gen + 1
  /\ tickState' = "idle"
  /\ pInterrupted' = [p \in Producers |->
       IF (pGen[p] = gen \/ activeProducer = p) /\ pState[p] \in {"waiting_slot", "running", "holding_frame"}
       THEN TRUE ELSE pInterrupted[p]]
  /\ UNCHANGED <<visible, closed, qFrame, pendingFrame, producerFinished, activeProducer,
                 nextDecodeSeq, expectedDisplaySeq, pState, pGen, pFrame,
                 frameOrderBroken, decodedAfterClose>>

SetInvisible ==
  /\ visible
  /\ gen < MaxGen
  /\ visible' = FALSE
  /\ IF running
     THEN /\ running' = FALSE
          /\ waitingForFrame' = FALSE
          /\ gen' = gen + 1
          /\ tickState' = "idle"
          /\ pInterrupted' = [p \in Producers |->
               IF (pGen[p] = gen \/ activeProducer = p) /\ pState[p] \in {"waiting_slot", "running", "holding_frame"}
               THEN TRUE ELSE pInterrupted[p]]
     ELSE UNCHANGED <<running, waitingForFrame, gen, tickState, pInterrupted>>
  /\ UNCHANGED <<shouldRunWhenVisible, closed, qFrame, pendingFrame, producerFinished, activeProducer,
                 nextDecodeSeq, expectedDisplaySeq, pState, pGen, pFrame,
                 frameOrderBroken, decodedAfterClose>>

SetVisible ==
  /\ ~visible
  /\ gen < MaxGen
  /\ visible' = TRUE
  /\ IF shouldRunWhenVisible /\ ~running /\ ~closed /\ ~(producerFinished /\ qFrame = 0)
     THEN /\ running' = TRUE
          /\ gen' = gen + 1
          /\ tickState' = "scheduled"
          /\ IF ~producerFinished /\ \E p \in Producers : pState[p] = "idle"
             THEN \E p \in Producers :
                    /\ pState[p] = "idle"
                    /\ pState' = [pState EXCEPT ![p] = "waiting_slot"]
                    /\ pGen' = [pGen EXCEPT ![p] = gen + 1]
                    /\ pInterrupted' = [pInterrupted EXCEPT ![p] = FALSE]
             ELSE UNCHANGED <<pState, pGen, pInterrupted>>
     ELSE UNCHANGED <<running, gen, tickState, pState, pGen, pInterrupted>>
  /\ UNCHANGED <<shouldRunWhenVisible, closed, qFrame, waitingForFrame, pendingFrame, producerFinished,
                 activeProducer, nextDecodeSeq, expectedDisplaySeq, pFrame, frameOrderBroken, decodedAfterClose>>

\* close() (lines 101-110).
Close ==
  /\ ~closed
  /\ closed' = TRUE
  /\ running' = FALSE
  /\ shouldRunWhenVisible' = FALSE
  /\ waitingForFrame' = FALSE
  /\ tickState' = "idle"
  /\ qFrame' = 0
  /\ pendingFrame' = 0
  /\ producerFinished' = TRUE
  /\ gen' = IF gen < MaxGen THEN gen + 1 ELSE gen
  /\ pInterrupted' = [p \in Producers |->
       IF pState[p] \in {"waiting_slot", "running", "holding_frame"} THEN TRUE ELSE pInterrupted[p]]
  /\ UNCHANGED <<visible, activeProducer, nextDecodeSeq, expectedDisplaySeq, pState, pGen, pFrame,
                 frameOrderBroken, decodedAfterClose>>

\* New producer waits on producerIdle until activeProducer == 0 (or exits if stale/interrupted/finished).
ProducerAcquireSlot(p) ==
  /\ pState[p] = "waiting_slot"
  /\ IF producerFinished \/ pGen[p] # gen \/ pInterrupted[p]
     THEN /\ pState' = [pState EXCEPT ![p] = "exited"]
          /\ UNCHANGED <<activeProducer>>
     ELSE /\ activeProducer = 0
          /\ activeProducer' = p
          /\ pState' = [pState EXCEPT ![p] = "running"]
  /\ UNCHANGED <<running, shouldRunWhenVisible, visible, closed, gen, qFrame, waitingForFrame,
                 pendingFrame, producerFinished, nextDecodeSeq, expectedDisplaySeq, tickState,
                 pGen, pFrame, pInterrupted, frameOrderBroken, decodedAfterClose>>

\* Active producer decodes or pops pendingFrame inside producerLock (lines 140-156); releases activeProducer on exit.
ProducerDecode(p) ==
  /\ pState[p] = "running"
  /\ IF pGen[p] # gen \/ pInterrupted[p] \/ producerFinished
     THEN /\ pState' = [pState EXCEPT ![p] = "exited"]
          /\ activeProducer' = 0
          /\ UNCHANGED <<pendingFrame, nextDecodeSeq, pFrame, decodedAfterClose>>
     ELSE IF pendingFrame # 0
          THEN /\ pFrame' = [pFrame EXCEPT ![p] = pendingFrame]
               /\ pendingFrame' = 0
               /\ pState' = [pState EXCEPT ![p] = "holding_frame"]
               /\ UNCHANGED <<activeProducer, nextDecodeSeq, decodedAfterClose>>
          ELSE /\ nextDecodeSeq <= MaxSeq
               /\ pFrame' = [pFrame EXCEPT ![p] = nextDecodeSeq]
               /\ nextDecodeSeq' = nextDecodeSeq + 1
               /\ pState' = [pState EXCEPT ![p] = "holding_frame"]
               /\ decodedAfterClose' = (decodedAfterClose \/ closed)
               /\ UNCHANGED <<activeProducer, pendingFrame>>
  /\ UNCHANGED <<running, shouldRunWhenVisible, visible, closed, gen,
                 qFrame, waitingForFrame, producerFinished, expectedDisplaySeq,
                 tickState, pGen, pInterrupted, frameOrderBroken>>

\* Active producer catches Throwable from session.decodeNextFrame() (lines 149-153); finally releases activeProducer.
ProducerError(p) ==
  /\ pState[p] = "running"
  /\ pGen[p] = gen /\ ~pInterrupted[p] /\ ~producerFinished /\ pendingFrame = 0
  /\ producerFinished' = TRUE
  /\ pState' = [pState EXCEPT ![p] = "exited"]
  /\ activeProducer' = 0
  /\ IF waitingForFrame
     THEN /\ waitingForFrame' = FALSE
          /\ tickState' = "scheduled"
     ELSE UNCHANGED <<waitingForFrame, tickState>>
  /\ UNCHANGED <<running, shouldRunWhenVisible, visible, closed, gen, qFrame,
                 pendingFrame, nextDecodeSeq, expectedDisplaySeq,
                 pGen, pFrame, pInterrupted, frameOrderBroken, decodedAfterClose>>

\* Active producer enqueues frame or saves carry-over to pendingFrame before finally releases activeProducer (lines 157-172).
ProducerPut(p) ==
  /\ pState[p] = "holding_frame"
  /\ IF pGen[p] # gen \/ pInterrupted[p]
     THEN /\ pendingFrame' = IF ~producerFinished /\ pendingFrame = 0 THEN pFrame[p] ELSE pendingFrame
          /\ pFrame' = [pFrame EXCEPT ![p] = 0]
          /\ pState' = [pState EXCEPT ![p] = "exited"]
          /\ activeProducer' = 0
          /\ UNCHANGED <<qFrame, waitingForFrame, tickState>>
     ELSE /\ qFrame = 0
          /\ qFrame' = pFrame[p]
          /\ pFrame' = [pFrame EXCEPT ![p] = 0]
          /\ pState' = [pState EXCEPT ![p] = "running"]
          /\ IF waitingForFrame
             THEN /\ waitingForFrame' = FALSE
                  /\ tickState' = "scheduled"
             ELSE UNCHANGED <<waitingForFrame, tickState>>
          /\ UNCHANGED <<pendingFrame, activeProducer>>
  /\ UNCHANGED <<running, shouldRunWhenVisible, visible, closed, gen,
                 producerFinished, nextDecodeSeq, expectedDisplaySeq,
                 pGen, pInterrupted, frameOrderBroken, decodedAfterClose>>

\* onTick() step 1: poll queue (lines 207-218).
TickPoll ==
  /\ tickState = "scheduled"
  /\ IF ~running
     THEN /\ tickState' = "idle"
          /\ UNCHANGED <<running, shouldRunWhenVisible, waitingForFrame, gen, qFrame,
                         expectedDisplaySeq, pInterrupted, frameOrderBroken>>
     ELSE IF qFrame # 0
          THEN /\ frameOrderBroken' = (frameOrderBroken \/ (qFrame # expectedDisplaySeq))
               /\ expectedDisplaySeq' = IF qFrame = expectedDisplaySeq THEN expectedDisplaySeq + 1 ELSE expectedDisplaySeq
               /\ qFrame' = 0
               /\ tickState' = "scheduled"
               /\ UNCHANGED <<running, shouldRunWhenVisible, waitingForFrame, gen, pInterrupted>>
          ELSE IF producerFinished
               THEN /\ running' = FALSE
                    /\ shouldRunWhenVisible' = FALSE
                    /\ waitingForFrame' = FALSE
                    /\ tickState' = "idle"
                    /\ gen' = IF gen < MaxGen THEN gen + 1 ELSE gen
                    /\ pInterrupted' = [p \in Producers |->
                         IF pState[p] \in {"waiting_slot", "running", "holding_frame"} THEN TRUE ELSE pInterrupted[p]]
                    /\ UNCHANGED <<qFrame, expectedDisplaySeq, frameOrderBroken>>
               ELSE /\ tickState' = "polling_empty"
                    /\ UNCHANGED <<running, shouldRunWhenVisible, waitingForFrame, gen, qFrame,
                                   expectedDisplaySeq, pInterrupted, frameOrderBroken>>
  /\ UNCHANGED <<visible, closed, pendingFrame, producerFinished, activeProducer, nextDecodeSeq, pState, pGen, pFrame, decodedAfterClose>>

\* onTick() step 2: arm waitingForFrame and re-check (queue.isNotEmpty() || producerFinished) (lines 215-219).
TickArmWait ==
  /\ tickState = "polling_empty"
  /\ IF ~running
     THEN /\ tickState' = "idle"
          /\ UNCHANGED <<waitingForFrame>>
     ELSE IF qFrame # 0 \/ producerFinished
          THEN /\ waitingForFrame' = FALSE
               /\ tickState' = "scheduled"
          ELSE /\ waitingForFrame' = TRUE
               /\ tickState' = "idle"
  /\ UNCHANGED <<running, shouldRunWhenVisible, visible, closed, gen, qFrame,
                 pendingFrame, producerFinished, activeProducer, nextDecodeSeq, expectedDisplaySeq,
                 pState, pGen, pFrame, pInterrupted, frameOrderBroken, decodedAfterClose>>

Done ==
  /\ (closed \/ gen = MaxGen \/ (producerFinished /\ ~running))
  /\ UNCHANGED vars

Next ==
  \/ Start
  \/ Stop
  \/ SetInvisible
  \/ SetVisible
  \/ Close
  \/ \E p \in Producers : ProducerAcquireSlot(p)
  \/ \E p \in Producers : ProducerDecode(p)
  \/ \E p \in Producers : ProducerError(p)
  \/ \E p \in Producers : ProducerPut(p)
  \/ TickPoll
  \/ TickArmWait
  \/ Done

Spec == Init /\ [][Next]_vars

TypeOK ==
  /\ running \in BOOLEAN
  /\ shouldRunWhenVisible \in BOOLEAN
  /\ visible \in BOOLEAN
  /\ closed \in BOOLEAN
  /\ gen \in 0..MaxGen
  /\ qFrame \in 0..MaxSeq
  /\ waitingForFrame \in BOOLEAN
  /\ pendingFrame \in 0..MaxSeq
  /\ producerFinished \in BOOLEAN
  /\ activeProducer \in 0..2
  /\ nextDecodeSeq \in 1..(MaxSeq + 1)
  /\ expectedDisplaySeq \in 1..(MaxSeq + 1)
  /\ tickState \in {"idle", "scheduled", "polling_empty"}
  /\ pState \in [Producers -> {"idle", "waiting_slot", "running", "holding_frame", "exited"}]
  /\ pGen \in [Producers -> 0..MaxGen]
  /\ pFrame \in [Producers -> 0..MaxSeq]
  /\ pInterrupted \in [Producers -> BOOLEAN]
  /\ frameOrderBroken \in BOOLEAN
  /\ decodedAfterClose \in BOOLEAN

FramesDisplayedInOrder == ~frameOrderBroken
NoStuckRunningWhenFinished == ~(running /\ producerFinished /\ qFrame = 0 /\ tickState = "idle")
ClosedNeverRunning == closed => (~running /\ ~shouldRunWhenVisible)
NoDecodeAfterClose == ~decodedAfterClose
====
