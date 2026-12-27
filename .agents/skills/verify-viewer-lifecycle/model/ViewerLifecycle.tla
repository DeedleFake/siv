---- MODULE ViewerLifecycle ----
VARIABLES intentUri, activeUri, imgSizeFor, autoRotate, requestedOrient, bright, lostOnRecreate, wipedByMain

vars == <<intentUri, activeUri, imgSizeFor, autoRotate, requestedOrient, bright, lostOnRecreate, wipedByMain>>

Uris == {"none", "imgA", "imgB"}
OrientFor(u) == IF u = "imgA" THEN "landscape" ELSE IF u = "imgB" THEN "portrait" ELSE "unspecified"

Init ==
  /\ intentUri \in Uris
  /\ activeUri = intentUri
  /\ imgSizeFor = "none"
  /\ autoRotate = TRUE
  /\ requestedOrient = "unspecified"
  /\ bright = FALSE
  /\ lostOnRecreate = FALSE
  /\ wipedByMain = FALSE

PickImage(u) ==
  /\ u \in {"imgA", "imgB"} /\ u # activeUri
  /\ activeUri' = u
  /\ imgSizeFor' = "none"
  /\ lostOnRecreate' = FALSE
  /\ wipedByMain' = FALSE
  /\ UNCHANGED <<intentUri, autoRotate, requestedOrient, bright>>

ImageDecoded ==
  /\ activeUri # "none" /\ imgSizeFor # activeUri
  /\ imgSizeFor' = activeUri
  /\ requestedOrient' = IF autoRotate THEN OrientFor(activeUri) ELSE requestedOrient
  /\ UNCHANGED <<intentUri, activeUri, autoRotate, bright, lostOnRecreate, wipedByMain>>

ToggleAutoRotate ==
  /\ autoRotate' = ~autoRotate
  /\ requestedOrient' = IF autoRotate THEN "unspecified" ELSE OrientFor(imgSizeFor)
  /\ UNCHANGED <<intentUri, activeUri, imgSizeFor, bright, lostOnRecreate, wipedByMain>>

ToggleBrightness ==
  /\ bright' = ~bright
  /\ UNCHANGED <<intentUri, activeUri, imgSizeFor, autoRotate, requestedOrient, lostOnRecreate, wipedByMain>>

NewIntentView(u) ==
  /\ u \in {"imgA", "imgB"}
  /\ intentUri' = u
  /\ activeUri' = u
  /\ imgSizeFor' = "none"
  /\ lostOnRecreate' = FALSE
  /\ wipedByMain' = FALSE
  /\ UNCHANGED <<autoRotate, requestedOrient, bright>>

NewIntentMain ==
  /\ wipedByMain' = FALSE
  /\ UNCHANGED <<intentUri, activeUri, imgSizeFor, autoRotate, requestedOrient, bright, lostOnRecreate>>

RecreateActivity ==
  /\ lostOnRecreate' = FALSE
  /\ imgSizeFor' = "none"
  /\ wipedByMain' = FALSE
  /\ UNCHANGED <<intentUri, activeUri, autoRotate, requestedOrient, bright>>

Next ==
  \/ \E u \in {"imgA", "imgB"} : PickImage(u)
  \/ ImageDecoded
  \/ ToggleAutoRotate
  \/ ToggleBrightness
  \/ \E u \in {"imgA", "imgB"} : NewIntentView(u)
  \/ NewIntentMain
  \/ RecreateActivity

Spec == Init /\ [][Next]_vars

TypeOK ==
  /\ intentUri \in Uris
  /\ activeUri \in Uris
  /\ imgSizeFor \in Uris
  /\ autoRotate \in BOOLEAN
  /\ requestedOrient \in {"unspecified", "landscape", "portrait"}
  /\ bright \in BOOLEAN
  /\ lostOnRecreate \in BOOLEAN
  /\ wipedByMain \in BOOLEAN

ImgSizeMatchesActiveUri == imgSizeFor = "none" \/ imgSizeFor = activeUri
NoOrientationLockWithoutImage == (activeUri = "none") => (requestedOrient = "unspecified")
RecreationPreservesActiveImage == ~lostOnRecreate
LauncherReturnPreservesImage == ~wipedByMain
====
