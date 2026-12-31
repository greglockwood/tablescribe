# Third-party software and models

Nothing here is in the repository. The scripts fetch the sources, and you import the models. None of it can use the network in the app, which has no internet permission. "Network code" says whether the original project contains any.

## In the app

| Component | Version | Licence | For | Network code |
| --- | --- | --- | --- | --- |
| [TinyASR](https://github.com/dkaraush/tinyasr) | `c2e03f26442ab2e4b9e14c3919a85eede2f86d84`, with [a patch](../patches/tinyasr-explicit-phrases.patch) | Apache-2.0 | Recognising words | No. No Rust dependencies |
| Rust standard library | 1.101.0 | MIT or Apache-2.0 | TinyASR | Yes, left out when linking |
| [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) | `22dbc2a3728837a5880203d713cdfa122dd39f75` (2.0.4) | Apache-2.0 | Finding and describing voices | Optional servers, not linked |
| [ONNX Runtime](https://github.com/microsoft/onnxruntime) | 1.32.0, **prebuilt** by the sherpa-onnx author in [onnxruntime-libs](https://github.com/csukuangfj/onnxruntime-libs) | MIT | Running the models | Not in this build |
| LLVM libc++ | NDK 28.2.13676358 | Apache-2.0 with LLVM exception | C++ | No |

`scripts/check-privacy.py` checks that none of the three native libraries imports a socket function.

The Java part has no third-party code.

sherpa-onnx fetches these sources while it builds, with checksums. Which of them end up in the library depends on its build; all are listed to be safe.

| Component | Version | Licence |
| --- | --- | --- |
| Eigen | 5.0.1 | MPL-2.0 |
| hclust-cpp (fastcluster) | 2026-02-25 | BSD-2-Clause |
| JSON for Modern C++ | 3.12.0 | MIT |
| kaldi-decoder | 0.6.5 | Apache-2.0 |
| kaldi-native-fbank | 1.24.0 | Apache-2.0 |
| kaldifst | 1.9.2 | Apache-2.0 |
| OpenFst | 1.8.5-2026-11-21 | Apache-2.0 |
| kaldi_native_io | 1.22.1 | Apache-2.0 |
| kaldi-hmm-gmm | See `cmake/kaldi-hmm-gmm.cmake` there | Apache-2.0 |
| simple-sentencepiece | 0.7 | Apache-2.0 |
| KISS FFT | `febd4caeed32e33ad8b2e0bb5ea77542c40f18ec` | BSD-3-Clause |
| utf8proc | See `cmake/utf8proc.cmake` there | MIT |
| Asio, WebSocket++ | 1.24.0, `b9aeec6eaf3d5610503439b4fae3581d9aff08e8` | BSL-1.0, BSD-3-Clause. For servers, not linked |

## Models

| Model | Source | Licence | SHA-256 after extracting |
| --- | --- | --- | --- |
| TinyASR `en-es-it-pt.tzf` | [TelegramMessenger/TinyASR](https://huggingface.co/TelegramMessenger/TinyASR) | Apache-2.0. Trained mainly on YODAS v3 (CC BY 3.0) | `93d31b5893148bc52012611ad0075fd84d1b51eee5b32bac8fca39fa1c8afdf3` |
| Silero VAD | The same; from [snakers4/silero-vad](https://github.com/snakers4/silero-vad) | MIT | `f6f4407b41e05e277e7f5cfd9b9ae957b1dfe763c6076a934734c0b448e09b31` |
| pyannote segmentation 3.0 | [sherpa-onnx release](https://github.com/k2-fsa/sherpa-onnx/releases/tag/speaker-segmentation-models); from [pyannote](https://huggingface.co/pyannote/segmentation-3.0) | MIT | `220ad67ca923bef2fa91f2390c786097bf305bceb5e261d4af67b38e938e1079` |
| 3D-Speaker ERes2Net base | [sherpa-onnx release](https://github.com/k2-fsa/sherpa-onnx/releases/tag/speaker-recongition-models); from [3D-Speaker](https://github.com/modelscope/3D-Speaker) | Apache-2.0 for the project. **Terms of the weights are not confirmed** | `f1ee61be04000b50392a63442e5dd9feaea7e81dddd494d3647cf1c3d88a1498` |

SHA-256 of the downloads:

- `en-es-it-pt.tzf.gz`: `7f2dcfcf16abd076769291aff538afa48ae08697c1ec69b90c7b9896f28b2e20`
- `silero_vad.onnx.gz`: `4f4fd094f7d05a852d037c5c190c91fd2c0b87047f4f788da63ad7322e7fbc13`
- `sherpa-onnx-pyannote-segmentation-3-0.tar.bz2`: `24615ee884c897d9d2ba09bb4d30da6bb1b15e685065962db5b02e76e4996488`

These are the files the app was tested with. The checksums were computed from the downloads, not published by the authors.

## Only for building and testing

| Component | Version | Licence |
| --- | --- | --- |
| Gradle | 8.10.2, checksum pinned | Apache-2.0 |
| Android Gradle Plugin | 8.8.2 | Apache-2.0 |
| JUnit | 4.13.2 | EPL-1.0 |
| JSON-java | 20240303 | Public domain |

The versions of what these depend on are not locked. CI runs GitHub's dependency review on pull requests, which only checks dependencies that GitHub's dependency graph can see: it is not a full scan of the Gradle or native dependencies, and it does not check licences.

## Before a release

An APK contains the libraries above, so a release must carry their licence texts and notices. Debug builds do not have them yet.
