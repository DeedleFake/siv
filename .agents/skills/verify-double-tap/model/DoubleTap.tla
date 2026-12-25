---- MODULE DoubleTap ----
EXTENDS Naturals
\* Post-fix model of detectDoubleTap & awaitSinglePointerUp (ViewerUi.kt)
VARIABLES phase, fingerCount, lastTouchWasMulti, firedBadPos, firedHeld, firedMulti, firedTriple, justFired

vars == <<phase, fingerCount, lastTouchWasMulti, firedBadPos, firedHeld, firedMulti, firedTriple, justFired>>

Init ==
  /\ phase = "idle"
  /\ fingerCount = 0
  /\ lastTouchWasMulti = FALSE
  /\ firedBadPos = FALSE
  /\ firedHeld = FALSE
  /\ firedMulti = FALSE
  /\ firedTriple = FALSE
  /\ justFired = FALSE

SingleDown ==
  /\ fingerCount = 0 /\ phase \in {"idle", "armed"}
  /\ fingerCount' = 1
  /\ phase' = IF phase = "idle" THEN "first_down" ELSE "second_down"
  /\ justFired' = FALSE
  /\ UNCHANGED <<lastTouchWasMulti, firedBadPos, firedHeld, firedMulti, firedTriple>>

\* Post-fix: awaitSinglePointerUp returns null when e.changes.size != 1, aborting and draining.
SecondFingerDown ==
  /\ fingerCount = 1 /\ phase \in {"first_down", "second_down"}
  /\ fingerCount' = 2
  /\ phase' = "draining"
  /\ lastTouchWasMulti' = FALSE
  /\ UNCHANGED <<firedBadPos, firedHeld, firedMulti, firedTriple, justFired>>

AllFingersUp ==
  /\ phase = "draining" /\ fingerCount = 2
  /\ fingerCount' = 0
  /\ phase' = "idle"
  /\ UNCHANGED <<lastTouchWasMulti, firedBadPos, firedHeld, firedMulti, firedTriple, justFired>>

UpFirst ==
  /\ phase = "first_down" /\ fingerCount = 1
  /\ phase' = "armed"
  /\ fingerCount' = 0
  /\ lastTouchWasMulti' = FALSE
  /\ UNCHANGED <<firedBadPos, firedHeld, firedMulti, firedTriple, justFired>>

UpSecondNearInWindow ==
  /\ phase = "second_down" /\ fingerCount = 1
  /\ phase' = "idle"
  /\ fingerCount' = 0
  /\ firedMulti' = lastTouchWasMulti
  /\ firedTriple' = justFired
  /\ justFired' = TRUE
  /\ lastTouchWasMulti' = FALSE
  /\ UNCHANGED <<firedBadPos, firedHeld>>

UpSecondFarOrBadTime ==
  /\ phase = "second_down" /\ fingerCount = 1
  /\ phase' = "armed"
  /\ fingerCount' = 0
  /\ lastTouchWasMulti' = FALSE
  /\ justFired' = FALSE
  /\ UNCHANGED <<firedBadPos, firedHeld, firedMulti, firedTriple>>

LongPressTimeout ==
  /\ phase \in {"first_down", "second_down"} /\ fingerCount = 1
  /\ phase' = "held"
  /\ UNCHANGED <<fingerCount, lastTouchWasMulti, firedBadPos, firedHeld, firedMulti, firedTriple, justFired>>

UpAfterHold ==
  /\ phase = "held" /\ fingerCount = 1
  /\ phase' = "idle"
  /\ fingerCount' = 0
  /\ lastTouchWasMulti' = FALSE
  /\ justFired' = FALSE
  /\ UNCHANGED <<firedBadPos, firedHeld, firedMulti, firedTriple>>

WindowExpire ==
  /\ phase = "armed" /\ fingerCount = 0
  /\ phase' = "idle"
  /\ lastTouchWasMulti' = FALSE
  /\ justFired' = FALSE
  /\ UNCHANGED <<fingerCount, firedBadPos, firedHeld, firedMulti, firedTriple>>

UriReset ==
  /\ phase' = "idle"
  /\ fingerCount' = 0
  /\ lastTouchWasMulti' = FALSE
  /\ justFired' = FALSE
  /\ UNCHANGED <<firedBadPos, firedHeld, firedMulti, firedTriple>>

Next ==
  \/ SingleDown
  \/ SecondFingerDown
  \/ AllFingersUp
  \/ UpFirst
  \/ UpSecondNearInWindow
  \/ UpSecondFarOrBadTime
  \/ LongPressTimeout
  \/ UpAfterHold
  \/ WindowExpire
  \/ UriReset

Spec == Init /\ [][Next]_vars

TypeOK ==
  /\ phase \in {"idle", "first_down", "armed", "second_down", "held", "draining"}
  /\ fingerCount \in 0..2
  /\ lastTouchWasMulti \in BOOLEAN
  /\ firedBadPos \in BOOLEAN
  /\ firedHeld \in BOOLEAN
  /\ firedMulti \in BOOLEAN
  /\ firedTriple \in BOOLEAN
  /\ justFired \in BOOLEAN

NoDoubleTapOnFarSecondTap == ~firedBadPos
NoDoubleTapOnHeldPress == ~firedHeld
NoDoubleTapOnTripleTap == ~firedTriple
NoDoubleTapOnMultiTouch == ~firedMulti
====
