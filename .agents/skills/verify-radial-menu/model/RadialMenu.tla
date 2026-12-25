---- MODULE RadialMenu ----
EXTENDS Naturals
\* Post-fix model of RadialMenu (app/src/main/java/dev/deedles/simpleimageviewer/ui/ViewerUi.kt)
VARIABLES fingers, phase, menuOpen, selected, itemsEmpty, lastReleaseLeaked, lastCommitted, committedWhenEmpty, cancelled

vars == <<fingers, phase, menuOpen, selected, itemsEmpty, lastReleaseLeaked, lastCommitted, committedWhenEmpty, cancelled>>

Init ==
  /\ fingers = 0
  /\ phase = "idle"
  /\ menuOpen = FALSE
  /\ selected = "none"
  /\ itemsEmpty \in BOOLEAN
  /\ lastReleaseLeaked = FALSE
  /\ lastCommitted = FALSE
  /\ committedWhenEmpty = FALSE
  /\ cancelled = FALSE

TwoFingersDown ==
  /\ phase = "idle" /\ fingers = 0
  /\ fingers' = 2
  /\ phase' = "holding"
  /\ lastReleaseLeaked' = FALSE
  /\ lastCommitted' = FALSE
  /\ committedWhenEmpty' = FALSE
  /\ cancelled' = FALSE
  /\ UNCHANGED <<menuOpen, selected, itemsEmpty>>

MovePastSlop ==
  /\ phase = "holding" /\ fingers = 2
  /\ phase' = "invalidated"
  /\ UNCHANGED <<fingers, menuOpen, selected, itemsEmpty, lastReleaseLeaked, lastCommitted, committedWhenEmpty, cancelled>>

LongPressTimeout ==
  /\ phase = "holding" /\ fingers = 2
  /\ IF itemsEmpty
     THEN /\ phase' = "draining"
          /\ UNCHANGED <<menuOpen, selected>>
     ELSE /\ phase' = "open"
          /\ menuOpen' = TRUE
          /\ selected' = "none"
  /\ UNCHANGED <<fingers, itemsEmpty, lastReleaseLeaked, lastCommitted, committedWhenEmpty, cancelled>>

SlideToSlice ==
  /\ phase = "open" /\ fingers = 2
  /\ selected' = "slice"
  /\ UNCHANGED <<fingers, phase, menuOpen, itemsEmpty, lastReleaseLeaked, lastCommitted, committedWhenEmpty, cancelled>>

SlideToCenter ==
  /\ phase = "open" /\ fingers = 2 /\ selected = "slice"
  /\ selected' = "none"
  /\ UNCHANGED <<fingers, phase, menuOpen, itemsEmpty, lastReleaseLeaked, lastCommitted, committedWhenEmpty, cancelled>>

\* Post-fix: consume all changes in e BEFORE breaking on first non-pressed pointer.
ReleaseFinger ==
  /\ phase = "open" /\ fingers = 2
  /\ fingers' = 1
  /\ phase' = "draining"
  /\ lastCommitted' = (selected = "slice" /\ ~itemsEmpty)
  /\ committedWhenEmpty' = FALSE
  /\ menuOpen' = FALSE
  /\ selected' = "none"
  /\ lastReleaseLeaked' = FALSE
  /\ UNCHANGED <<itemsEmpty, cancelled>>

DrainDone ==
  /\ phase = "draining" /\ fingers \in {1, 2}
  /\ fingers' = 0
  /\ phase' = "idle"
  /\ lastReleaseLeaked' = FALSE
  /\ UNCHANGED <<menuOpen, selected, itemsEmpty, lastCommitted, committedWhenEmpty, cancelled>>

InvalidatedUp ==
  /\ phase = "invalidated" /\ fingers = 2
  /\ fingers' = 0
  /\ phase' = "idle"
  /\ UNCHANGED <<menuOpen, selected, itemsEmpty, lastReleaseLeaked, lastCommitted, committedWhenEmpty, cancelled>>

\* Post-fix: rememberUpdatedState + pointerInput(Unit) keeps the gesture alive when items changes.
ItemsChanged ==
  /\ itemsEmpty' = ~itemsEmpty
  /\ UNCHANGED <<fingers, phase, menuOpen, selected, lastReleaseLeaked, lastCommitted, committedWhenEmpty, cancelled>>

\* Post-fix: try/finally clears menuOpen and selected on ACTION_CANCEL / coroutine cancellation.
SystemCancel ==
  /\ phase \in {"holding", "open"} /\ fingers = 2
  /\ fingers' = 0
  /\ phase' = "idle"
  /\ menuOpen' = FALSE
  /\ selected' = "none"
  /\ cancelled' = TRUE
  /\ lastCommitted' = FALSE
  /\ committedWhenEmpty' = FALSE
  /\ lastReleaseLeaked' = FALSE
  /\ UNCHANGED <<itemsEmpty>>

Next ==
  \/ TwoFingersDown
  \/ MovePastSlop
  \/ LongPressTimeout
  \/ SlideToSlice
  \/ SlideToCenter
  \/ ReleaseFinger
  \/ DrainDone
  \/ InvalidatedUp
  \/ ItemsChanged
  \/ SystemCancel

Spec == Init /\ [][Next]_vars

TypeOK ==
  /\ fingers \in 0..2
  /\ phase \in {"idle", "holding", "invalidated", "open", "draining"}
  /\ menuOpen \in BOOLEAN
  /\ selected \in {"none", "slice"}
  /\ itemsEmpty \in BOOLEAN
  /\ lastReleaseLeaked \in BOOLEAN
  /\ lastCommitted \in BOOLEAN
  /\ committedWhenEmpty \in BOOLEAN
  /\ cancelled \in BOOLEAN

NoStuckOverlayWhenNoFingers == (fingers = 0 /\ phase = "idle") => (~menuOpen /\ selected = "none")
NoLeakedReleaseEvent == ~lastReleaseLeaked
NoCommitOnCancel == cancelled => ~lastCommitted
NoOpenAfterSlopInvalidation == phase = "invalidated" => ~menuOpen
NoCommitWhenEmpty == ~committedWhenEmpty
====
