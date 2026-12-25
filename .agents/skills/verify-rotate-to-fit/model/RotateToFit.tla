---- MODULE RotateToFit ----
EXTENDS Integers
\* Post-fix model of RotateToFit (ViewerUi.kt)
VARIABLES natural, actualRot, viewAttached, trackedRot, image, autoRotate

vars == <<natural, actualRot, viewAttached, trackedRot, image, autoRotate>>

Rotations == {0, 90, 180, 270}
WindowOrient(nat, r) ==
  IF r \in {0, 180} THEN nat
  ELSE IF nat = "portrait" THEN "landscape" ELSE "portrait"

Opposite(o) == IF o = "portrait" THEN "landscape" ELSE IF o = "landscape" THEN "portrait" ELSE "none"

ShouldRotate(img, win, en) == en /\ img # "none" /\ Opposite(img) = win

ChosenTurn(img, win, en, r) ==
  IF ~ShouldRotate(img, win, en) THEN "none"
  ELSE IF (r = 90) \/ (r = 0 /\ win = "portrait") THEN "ccw"
  ELSE "cw"

ExpectedTurn(nat, r, img, en) ==
  LET win == WindowOrient(nat, r)
      off == IF nat = "portrait" THEN 90 ELSE 0
      distNat(d) == LET m == (d + r) % 360 IN IF m <= 360 - m THEN m ELSE 360 - m
      distTgt(d) == LET m == (d + r + off) % 360 IN IF m <= 360 - m THEN m ELSE 360 - m
  IN IF ~ShouldRotate(img, win, en) THEN "none"
     ELSE IF distTgt(90) < distTgt(270) THEN "cw"
     ELSE IF distTgt(270) < distTgt(90) THEN "ccw"
     ELSE IF distNat(90) <= distNat(270) THEN "cw"
     ELSE "ccw"

Init ==
  /\ natural \in {"portrait", "landscape"}
  /\ actualRot \in Rotations
  /\ viewAttached = FALSE
  /\ trackedRot = 0
  /\ image \in {"none", "portrait", "landscape", "square"}
  /\ autoRotate = TRUE

\* Post-fix: OnAttachStateChangeListener refreshes trackedRot when attached.
AttachView ==
  /\ ~viewAttached
  /\ viewAttached' = TRUE
  /\ trackedRot' = actualRot
  /\ UNCHANGED <<natural, actualRot, image, autoRotate>>

\* Post-fix: DisplayListener checks view.display?.displayId == id before updating.
RotateDisplay(r) ==
  /\ r # actualRot
  /\ actualRot' = r
  /\ trackedRot' = IF viewAttached THEN r ELSE trackedRot
  /\ UNCHANGED <<natural, viewAttached, image, autoRotate>>

OtherDisplayChanged ==
  UNCHANGED vars

ChangeImage(im) ==
  /\ im # image
  /\ image' = im
  /\ UNCHANGED <<natural, actualRot, viewAttached, trackedRot, autoRotate>>

ToggleAutoRotate ==
  /\ autoRotate' = ~autoRotate
  /\ UNCHANGED <<natural, actualRot, viewAttached, trackedRot, image>>

Next ==
  \/ AttachView
  \/ \E r \in Rotations : RotateDisplay(r)
  \/ OtherDisplayChanged
  \/ \E im \in {"none", "portrait", "landscape", "square"} : ChangeImage(im)
  \/ ToggleAutoRotate

Spec == Init /\ [][Next]_vars

TypeOK ==
  /\ natural \in {"portrait", "landscape"}
  /\ actualRot \in Rotations
  /\ viewAttached \in BOOLEAN
  /\ trackedRot \in Rotations
  /\ image \in {"none", "portrait", "landscape", "square"}
  /\ autoRotate \in BOOLEAN

TrackedRotationMatchesDisplayWhenAttached == viewAttached => (trackedRot = actualRot)
MismatchFilledWhenEnabled ==
  (autoRotate /\ image \in {"portrait", "landscape"} /\ image # WindowOrient(natural, trackedRot))
    => ChosenTurn(image, WindowOrient(natural, trackedRot), autoRotate, trackedRot) # "none"
NoUnnecessaryTurn ==
  (~autoRotate \/ image \in {"none", "square"} \/ image = WindowOrient(natural, trackedRot))
    => ChosenTurn(image, WindowOrient(natural, trackedRot), autoRotate, trackedRot) = "none"
TurnMatchesPhysicalTop ==
  viewAttached => (ChosenTurn(image, WindowOrient(natural, trackedRot), autoRotate, trackedRot) = ExpectedTurn(natural, actualRot, image, autoRotate))
====
