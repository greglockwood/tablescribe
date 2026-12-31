# Third-party software and models

This source bundle includes only original application code and references to upstream libraries/models. No external source trees, weights, shared libraries or third-party binaries are included.

- TinyASR / dkaraush: Apache 2.0; project and model terms: https://github.com/dkaraush/tinyasr ; https://huggingface.co/TelegramMessenger/TinyASR. Upstream cites YODAS v3 CC BY 3.0 training corpus and Silero VAD (MIT). Retain official notices and verify per-model/dataset attribution on distribution.
- sherpa-onnx: Apache 2.0; https://github.com/k2-fsa/sherpa-onnx ; API and model docs: https://k2-fsa.github.io/sherpa/onnx/speaker-diarization/models.html
- ONNX Runtime: MIT; https://github.com/microsoft/onnxruntime ; audit full transitive dependency chain and notices.
- Pyannote segmentation 3.0: MIT model licence (CNRS); https://huggingface.co/pyannote/segmentation-3.0/blob/main/LICENSE . The suggested ONNX conversion is from sherpa-onnx's official release; retain its licence and README.
- 3D-Speaker: Apache 2.0 source project; https://github.com/modelscope/3D-Speaker . Confirm exact ERes2Net weight licence and provenance before redistributing; the code licence alone does not prove weight redistribution permissions.
- Android toolchain and OS platform libraries: see official SDK and NDK terms.

A future release must include any mandatory upstream licence and NOTICE files from the exact dependencies and model weights it distributes.
