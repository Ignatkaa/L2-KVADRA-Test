# Hawkeye AI Engine v2.2: local visual target recognition

## Research
- AIWalker Engine: the official site and Instagram were not accessible during research. Public descriptions of the September 11 2026 tutorial and demos advertise screen analysis, AI target detection, pixel/numeric recognition, farming and assist, healing and buffing. The actual video frames and full feature set were not verified.
- https://habr.com/ru/articles/346258/ and https://github.com/maaaxim/bot: desktop Python/OpenCV prototype.
- https://habr.com/ru/articles/711168/ and https://github.com/ivanovd422/KotlinClicker: desktop Kotlin/OpenCV prototype using visual target cues.
- https://habr.com/ru/companies/yadro/articles/850786/: Android native computer vision and mobile YOLO deployment.
- https://developers.google.com/ml-kit/vision/text-recognition/v2/android: bundled Latin OCR model.

## Implemented
- Target panel title is read asynchronously on device, using bundled ML Kit Latin OCR.
- The OCR result is invalidated when title pixels change or the panel disappears. No full-screen capture is sent to OCR.
- Optional exact name allowlist entered via FILTER MOBS / OCR. Empty list preserves original combat.
- With a nonempty filter, unknown names block automatic attacks. Rejected confirmed targets are cycled through the existing Target button; unknown name after 12 seconds causes a protective pause.
- No speculative touches on unverified world objects.
- Filter settings take effect on a new session. Existing 120-minute settings, 0.5-second interval, overlay and stop controls unchanged.
- Character HP/MP not part of combat logic.

## Tablet validation
First test with empty filter: observe names on known selected mobs and check the diagnostic OCR text. Then enter exact English names as displayed, test in a permitted environment and verify rejected targets are not attacked. Stop if OCR repeatedly fails. Actual game OCR accuracy, performance, and filtering are not yet validated on KVADRA.

## Future work (not implemented)
World-object detection / YOLO trained on L2Meta frames, skill priorities and cooldown recognition, navigation and obstruction handling, loot collection. No anti-cheat bypass or stealth functionality planned.
