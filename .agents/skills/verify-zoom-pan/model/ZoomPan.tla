---- MODULE ZoomPan ----
EXTENDS Naturals
\* Post-fix model of ZoomableAsyncImage (ViewerUi.kt), keeping the intentionally skipped spring bounce finding.
VARIABLES uri, scale, offsetClamped, container, activeAnims, animDir, userInteracted, gesturedWhileAnimating

vars == <<uri, scale, offsetClamped, container, activeAnims, animDir, userInteracted, gesturedWhileAnimating>>

Init ==
  /\ uri = "A"
  /\ scale = "1x"
  /\ offsetClamped = TRUE
  /\ container = "landscape"
  /\ activeAnims = 0
  /\ animDir = "none"
  /\ userInteracted = FALSE
  /\ gesturedWhileAnimating = FALSE

\* Post-fix: animJob?.cancel() ensures at most one animation runs at a time.
DoubleTap ==
  /\ activeAnims' = 1
  /\ animDir' = IF scale \in {"3x", "8x"} THEN "out" ELSE "in"
  /\ userInteracted' = TRUE
  /\ gesturedWhileAnimating' = FALSE
  /\ UNCHANGED <<uri, scale, offsetClamped, container>>

AnimTick ==
  /\ activeAnims > 0
  /\ scale' = IF animDir = "in" THEN "3x" ELSE "1x"
  /\ UNCHANGED <<uri, offsetClamped, container, activeAnims, animDir, userInteracted, gesturedWhileAnimating>>

\* Intentionally unfixed UX finding: Spring(DampingRatioLowBouncy) overshoots below 1.0 during zoom-out.
AnimBounceUndershoot ==
  /\ activeAnims > 0 /\ animDir = "out"
  /\ scale' = "under"
  /\ UNCHANGED <<uri, offsetClamped, container, activeAnims, animDir, userInteracted, gesturedWhileAnimating>>

AnimComplete ==
  /\ activeAnims > 0
  /\ scale' = IF animDir = "in" THEN "3x" ELSE "1x"
  /\ offsetClamped' = TRUE
  /\ activeAnims' = activeAnims - 1
  /\ animDir' = IF activeAnims = 1 THEN "none" ELSE animDir
  /\ UNCHANGED <<uri, container, userInteracted, gesturedWhileAnimating>>

\* Post-fix: detectTransformGestures cancels animJob before mutating scale/offset.
PinchOrPan ==
  /\ scale' \in {"1x", "3x", "8x"}
  /\ offsetClamped' = TRUE
  /\ activeAnims' = 0
  /\ animDir' = "none"
  /\ userInteracted' = TRUE
  /\ gesturedWhileAnimating' = FALSE
  /\ UNCHANGED <<uri, container>>

\* Post-fix: LaunchedEffect(uri) cancels animJob before resetting scale/offset.
UriChanged ==
  /\ uri' = IF uri = "A" THEN "B" ELSE "A"
  /\ scale' = "1x"
  /\ offsetClamped' = TRUE
  /\ activeAnims' = 0
  /\ animDir' = "none"
  /\ userInteracted' = FALSE
  /\ gesturedWhileAnimating' = FALSE
  /\ UNCHANGED <<container>>

\* Post-fix: Modifier.onSizeChanged re-clamps offset to the new container size.
ContainerResized ==
  /\ container' = IF container = "landscape" THEN "portrait" ELSE "landscape"
  /\ offsetClamped' = TRUE
  /\ UNCHANGED <<uri, scale, activeAnims, animDir, userInteracted, gesturedWhileAnimating>>

Next ==
  \/ DoubleTap
  \/ AnimTick
  \/ AnimBounceUndershoot
  \/ AnimComplete
  \/ PinchOrPan
  \/ UriChanged
  \/ ContainerResized

Spec == Init /\ [][Next]_vars

TypeOK ==
  /\ uri \in {"A", "B"}
  /\ scale \in {"under", "1x", "3x", "8x"}
  /\ offsetClamped \in BOOLEAN
  /\ container \in {"landscape", "portrait"}
  /\ activeAnims \in 0..2
  /\ animDir \in {"none", "in", "out"}
  /\ userInteracted \in BOOLEAN
  /\ gesturedWhileAnimating \in BOOLEAN

AtMostOneAnimation == activeAnims <= 1
NewUriStaysReset == (~userInteracted) => (scale = "1x" /\ offsetClamped)
GestureStopsAnimation == ~gesturedWhileAnimating
OffsetAlwaysClamped == offsetClamped
ScaleNeverUndershoots == scale # "under"
====
