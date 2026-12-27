---- MODULE ViewerLifecycle ----
VARIABLES intentUri, activeUri, imgSizeFor, oriented, loadError, autoRotate, requestedOrient, bright, lostOnRecreate, wipedByMain

vars == <<intentUri, activeUri, imgSizeFor, oriented, loadError, autoRotate, requestedOrient, bright, lostOnRecreate, wipedByMain>>

Uris == {"none", "imgA", "imgB"}
OrientFor(u) == IF u = "imgA" THEN "landscape" ELSE IF u = "imgB" THEN "portrait" ELSE "unspecified"

Init ==
  /\ intentUri \in Uris
  /\ activeUri = intentUri
  /\ imgSizeFor = "none"
  /\ oriented = FALSE
  /\ loadError = FALSE
  /\ autoRotate = TRUE
  /\ requestedOrient = "unspecified"
  /\ bright = FALSE
  /\ lostOnRecreate = FALSE
  /\ wipedByMain = FALSE

PickImage(u) ==
  /\ u \in {"imgA", "imgB"} /\ u # activeUri
  /\ activeUri' = u
  /\ imgSizeFor' = "none"
  /\ loadError' = FALSE
  /\ lostOnRecreate' = FALSE
  /\ wipedByMain' = FALSE
  /\ UNCHANGED <<intentUri, oriented, autoRotate, requestedOrient, bright>>

ImageDecoded ==
  /\ activeUri # "none" /\ imgSizeFor # activeUri
  /\ imgSizeFor' = activeUri
  /\ loadError' = FALSE
  /\ oriented' = IF autoRotate THEN TRUE ELSE oriented
  /\ requestedOrient' = IF autoRotate THEN OrientFor(activeUri) ELSE requestedOrient
  /\ UNCHANGED <<intentUri, activeUri, autoRotate, bright, lostOnRecreate, wipedByMain>>

ImageLoadError ==
  /\ activeUri # "none" /\ ~loadError
  /\ imgSizeFor' = "none"
  /\ loadError' = TRUE
  /\ oriented' = IF oriented THEN FALSE ELSE oriented
  /\ requestedOrient' = IF oriented THEN "unspecified" ELSE requestedOrient
  /\ UNCHANGED <<intentUri, activeUri, autoRotate, bright, lostOnRecreate, wipedByMain>>

ToggleAutoRotate ==
  /\ autoRotate' = ~autoRotate
  /\ oriented' = IF autoRotate THEN FALSE ELSE IF imgSizeFor # "none" THEN TRUE ELSE oriented
  /\ requestedOrient' = IF autoRotate THEN "unspecified" ELSE IF imgSizeFor # "none" THEN OrientFor(imgSizeFor) ELSE requestedOrient
  /\ UNCHANGED <<intentUri, activeUri, imgSizeFor, loadError, bright, lostOnRecreate, wipedByMain>>

ToggleBrightness ==
  /\ bright' = ~bright
  /\ UNCHANGED <<intentUri, activeUri, imgSizeFor, oriented, loadError, autoRotate, requestedOrient, lostOnRecreate, wipedByMain>>

NewIntentView(u) ==
  /\ u \in {"imgA", "imgB"}
  /\ intentUri' = u
  /\ activeUri' = u
  /\ imgSizeFor' = "none"
  /\ loadError' = FALSE
  /\ lostOnRecreate' = FALSE
  /\ wipedByMain' = FALSE
  /\ UNCHANGED <<oriented, autoRotate, requestedOrient, bright>>

NewIntentMain ==
  /\ wipedByMain' = FALSE
  /\ UNCHANGED <<intentUri, activeUri, imgSizeFor, oriented, loadError, autoRotate, requestedOrient, bright, lostOnRecreate>>

RecreateActivity ==
  /\ lostOnRecreate' = FALSE
  /\ imgSizeFor' = "none"
  /\ loadError' = FALSE
  /\ oriented' = FALSE
  /\ wipedByMain' = FALSE
  /\ UNCHANGED <<intentUri, activeUri, autoRotate, requestedOrient, bright>>

Next ==
  \/ \E u \in {"imgA", "imgB"} : PickImage(u)
  \/ ImageDecoded
  \/ ImageLoadError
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
  /\ oriented \in BOOLEAN
  /\ loadError \in BOOLEAN
  /\ autoRotate \in BOOLEAN
  /\ requestedOrient \in {"unspecified", "landscape", "portrait"}
  /\ bright \in BOOLEAN
  /\ lostOnRecreate \in BOOLEAN
  /\ wipedByMain \in BOOLEAN

ImgSizeMatchesActiveUri == imgSizeFor = "none" \/ imgSizeFor = activeUri
NoOrientationLockWithoutImage == (activeUri = "none") => (requestedOrient = "unspecified")
NoOrientationLockOnLoadError == loadError => (requestedOrient = "unspecified")
RecreationPreservesActiveImage == ~lostOnRecreate
LauncherReturnPreservesImage == ~wipedByMain
====
