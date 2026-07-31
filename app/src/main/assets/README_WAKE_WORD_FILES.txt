This app expects trained openWakeWord model files here:

  hey_tailor.onnx      (default)
  hey_buddy.onnx        (alternate)
  hey_assistant.onnx    (alternate)

  melspectrogram.onnx   (shared feature-extraction model, all wake words)
  embedding_model.onnx  (shared feature-extraction model, all wake words)

None of these are included — the three keyword models are specific to
whatever phrase you train and can't be generated without going through
the training pipeline; melspectrogram.onnx and embedding_model.onnx are
generic openWakeWord support models (same file for any wake word).

To get them:
1. Use the openWakeWord training pipeline:
   https://github.com/dscripka/openWakeWord
   (the repo's README links a Google Colab notebook that walks through
   recording/synthesizing samples and training a model for a phrase
   like "Hey Tailor" without needing your own GPU)
2. Export the trained model as ONNX and place it in this folder with
   the exact filename WakeWordPrefs.AVAILABLE_KEYWORDS expects (or edit
   that map to match whatever you actually name your files)
3. Grab melspectrogram.onnx and embedding_model.onnx — the openWakeWord-
   android-kt sample app includes copies of these, or export them per
   the openWakeWord repo's instructions — and place them here too
4. Repeat step 1-2 for any additional wake-word names you want to offer

Unlike the previous Porcupine setup, there's no vendor account, access
key, or per-platform download step — just the .onnx files above.
