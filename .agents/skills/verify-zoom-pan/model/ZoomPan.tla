---- MODULE ZoomPan ----
EXTENDS Naturals
VARIABLES uri, scale, offsetClamped, container, imageSize, loadError, activeAnims, animDir, animGoalStale, userInteracted, gesturedWhileAnimating

vars == <<uri, scale, offsetClamped, container, imageSize, loadError, activeAnims, animDir, animGoalStale, userInteracted, gesturedWhileAnimating>>

Init ==
  /\ uri = "A"
  /\ scale = "1x"
  /\ offsetClamped = TRUE
  /\ container = "landscape"
  /\ imageSize = "none"
  /\ loadError = FALSE
  /\ activeAnims = 0
  /\ animDir = "none"
  /\ animGoalStale = FALSE
  /\ userInteracted = FALSE
  /\ gesturedWhileAnimating = FALSE

\* Under MainActivity's error overlay (onErrorClick = open), taps on loadError open the picker instead of zooming.
DoubleTap ==
  /\ ~loadError
  /\ activeAnims' = 1
  /\ animDir' = IF scale \in {"3x", "8x"} THEN "out" ELSE "in"
  /\ animGoalStale' = FALSE
  /\ userInteracted' = TRUE
  /\ gesturedWhileAnimating' = FALSE
  /\ UNCHANGED <<uri, scale, offsetClamped, container, imageSize, loadError>>

\* Each animation frame clamps offset against current (boxSize, imageSize).
AnimTick ==
  /\ activeAnims > 0
  /\ scale' = IF animDir = "in" THEN "3x" ELSE "1x"
  /\ offsetClamped' = TRUE
  /\ UNCHANGED <<uri, container, imageSize, loadError, activeAnims, animDir, animGoalStale, userInteracted, gesturedWhileAnimating>>

\* Intended behavior: Spring(DampingRatioLowBouncy) bounces briefly below 1.0 during zoom-out before settling at 1.0.
AnimBounceUndershoot ==
  /\ activeAnims > 0 /\ animDir = "out"
  /\ scale' = "under"
  /\ UNCHANGED <<uri, offsetClamped, container, imageSize, loadError, activeAnims, animDir, animGoalStale, userInteracted, gesturedWhileAnimating>>

AnimComplete ==
  /\ activeAnims > 0
  /\ scale' = IF animDir = "in" THEN "3x" ELSE "1x"
  /\ offsetClamped' = TRUE
  /\ activeAnims' = activeAnims - 1
  /\ animDir' = IF activeAnims = 1 THEN "none" ELSE animDir
  /\ animGoalStale' = IF activeAnims = 1 THEN FALSE ELSE animGoalStale
  /\ UNCHANGED <<uri, container, imageSize, loadError, userInteracted, gesturedWhileAnimating>>

PinchOrPan ==
  /\ scale' \in {"1x", "3x", "8x"}
  /\ offsetClamped' = TRUE
  /\ activeAnims' = 0
  /\ animDir' = "none"
  /\ animGoalStale' = FALSE
  /\ userInteracted' = TRUE
  /\ gesturedWhileAnimating' = FALSE
  /\ UNCHANGED <<uri, container, imageSize, loadError>>

UriChanged ==
  /\ uri' = IF uri = "A" THEN "B" ELSE "A"
  /\ scale' = "1x"
  /\ offsetClamped' = TRUE
  /\ imageSize' = "none"
  /\ loadError' = FALSE
  /\ activeAnims' = 0
  /\ animDir' = "none"
  /\ animGoalStale' = FALSE
  /\ userInteracted' = FALSE
  /\ gesturedWhileAnimating' = FALSE
  /\ UNCHANGED <<container>>

ContainerResized ==
  /\ container' = IF container = "landscape" THEN "portrait" ELSE "landscape"
  /\ offsetClamped' = TRUE
  /\ animGoalStale' = IF activeAnims > 0 /\ animDir = "in" THEN TRUE ELSE animGoalStale
  /\ UNCHANGED <<uri, scale, imageSize, loadError, activeAnims, animDir, userInteracted, gesturedWhileAnimating>>

ImageLoaded(sz) ==
  /\ sz \in {"portrait", "landscape"} /\ sz # imageSize
  /\ imageSize' = sz
  /\ loadError' = FALSE
  /\ offsetClamped' = TRUE
  /\ animGoalStale' = IF activeAnims > 0 /\ animDir = "in" THEN TRUE ELSE animGoalStale
  /\ UNCHANGED <<uri, scale, container, activeAnims, animDir, userInteracted, gesturedWhileAnimating>>

\* AsyncImagePainter.State.Error cancels animJob and resets scale/offset.
ImageLoadError ==
  /\ ~loadError
  /\ activeAnims' = 0
  /\ animDir' = "none"
  /\ animGoalStale' = FALSE
  /\ scale' = "1x"
  /\ offsetClamped' = TRUE
  /\ imageSize' = "none"
  /\ loadError' = TRUE
  /\ UNCHANGED <<uri, container, userInteracted, gesturedWhileAnimating>>

Next ==
  \/ DoubleTap
  \/ AnimTick
  \/ AnimBounceUndershoot
  \/ AnimComplete
  \/ PinchOrPan
  \/ UriChanged
  \/ ContainerResized
  \/ \E sz \in {"portrait", "landscape"} : ImageLoaded(sz)
  \/ ImageLoadError

Spec == Init /\ [][Next]_vars

TypeOK ==
  /\ uri \in {"A", "B"}
  /\ scale \in {"under", "1x", "3x", "8x"}
  /\ offsetClamped \in BOOLEAN
  /\ container \in {"landscape", "portrait"}
  /\ imageSize \in {"none", "portrait", "landscape"}
  /\ loadError \in BOOLEAN
  /\ activeAnims \in 0..2
  /\ animDir \in {"none", "in", "out"}
  /\ animGoalStale \in BOOLEAN
  /\ userInteracted \in BOOLEAN
  /\ gesturedWhileAnimating \in BOOLEAN

AtMostOneAnimation == activeAnims <= 1
NewUriStaysReset == (~userInteracted) => (scale = "1x" /\ offsetClamped)
GestureStopsAnimation == ~gesturedWhileAnimating
OffsetAlwaysClamped == offsetClamped
SettledScaleAtLeastOne == (activeAnims = 0) => (scale # "under")
NoActiveAnimOnLoadError == loadError => (activeAnims = 0)
====
