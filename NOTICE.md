# Third-party notices

Bolkey's own code is under the BSD 3-Clause License (see `LICENSE`). It includes or uses the following.

## Included in the app

| What | Where | Source | License |
|---|---|---|---|
| English word list with frequencies | `keyboard/app/src/main/assets/dict_en.txt` | Android Open Source Project (AOSP) LatinIME `en_US` word list | Apache License 2.0 |
| British English words (UK and India spelling) | `keyboard/app/src/main/assets/dict_en_gb.txt` | AOSP LatinIME `en_GB` word list (via the aosp-dictionaries collection), words not in the US list | Apache License 2.0 |
| Indian names and places | `keyboard/app/src/main/assets/names_in.txt` | Wikidata (first names and family names); GeoNames, geonames.org (places); AI4Bharat Aksharantar (spellings) | CC0 (Wikidata); CC BY 4.0 (GeoNames, Aksharantar) |
| Emoji list and groups | `keyboard/app/src/main/assets/emoji.txt` | Unicode `emoji-test.txt` 15.1 | Unicode License v3 |
| Emoji names and search keywords | `keyboard/app/src/main/assets/emoji_en.tsv` | Unicode CLDR 49 English annotations (built with `tools/emoji/build_emoji_keywords.py`) | Unicode License v3 |
| Icons | `keyboard/app/src/main/res/drawable/ic_*.xml` (except the app icon, the Shift icons and the incognito icon) | Google Material Symbols | Apache License 2.0 |

## Used at build time (downloaded, not in this repository)

| What | Source | License |
|---|---|---|
| sherpa-onnx Android library (speech recognition runtime) | https://github.com/k2-fsa/sherpa-onnx | Apache License 2.0 |
| ONNX Runtime (inside the sherpa-onnx library, shipped in the APK) | https://github.com/microsoft/onnxruntime | MIT License |
| Kotlin standard library (shipped in the APK) | https://github.com/JetBrains/kotlin | Apache License 2.0 |
| AI Chat library by Arm (Clean-up runtime, shipped in the APK) | https://github.com/arm/ai-chat | Apache License 2.0 |
| llama.cpp and ggml (inside the AI Chat library) | https://github.com/ggml-org/llama.cpp | MIT License |
| KleidiAI (inside the AI Chat library) | https://github.com/ARM-software/kleidiai | Apache License 2.0 |
| OpenMP runtime, libomp (inside the AI Chat library) | https://github.com/llvm/llvm-project | Apache License 2.0 with LLVM Exceptions |
| kotlinx.coroutines (shipped in the APK) | https://github.com/Kotlin/kotlinx.coroutines | Apache License 2.0 |

## Downloaded by the app when the user asks

Speech models (from Hugging Face, pinned to exact revisions in `keyboard/app/src/main/assets/catalog.json`):

| Model | License |
|---|---|
| Fluid Speech Pro (FluidVoice Labs) | CC BY 4.0 |
| Parakeet TDT 0.6B v2 (NVIDIA, sherpa-onnx export) | CC BY 4.0 |
| Moonshine Base and Tiny (Useful Sensors, sherpa-onnx export) | MIT |
| Whisper Base Hinglish (abhishekgautamm/whisper-base-hinglish, fine-tune of OpenAI Whisper base; converted to ONNX by Bolkey; not offered for download yet, import only) | MIT |
| Shruti Hindi and Marathi (Udgam Labs) | Apache License 2.0 |

Clean-up text models (GGUF files from Hugging Face, pinned in the `llms` list of `catalog.json`):

| Model | License |
|---|---|
| SmolLM3 3B (Hugging Face; ggml-org Q4_K_M and Unsloth Q4_0 GGUF) | Apache License 2.0 |
| Qwen3 1.7B (Alibaba Qwen, Unsloth GGUF) | Apache License 2.0 |

Voice models > Find more models reads the public Hugging Face Open ASR Leaderboard (https://huggingface.co/spaces/hf-audio/open_asr_leaderboard) when the user taps Check. Each model it lists comes from a sherpa-onnx export on Hugging Face and shows its own license in the app.

Language packs (from https://github.com/shrikant-joshi/bolkey-packs, built with `tools/packs/build_packs.py`):

| Data | License |
|---|---|
| AI4Bharat Aksharantar (Hindi and Marathi spellings in Latin letters, Indian names) | CC BY 4.0 |
| Leipzig Corpora Collection word counts (news and Wikipedia corpora) | CC BY 4.0 (downloaded corpora; see https://wortschatz.uni-leipzig.de/en/download) |
| Wikidata (Indian first names and family names) | CC0 |
| GeoNames (Indian places, geonames.org) | CC BY 4.0 |

Leipzig Corpora Collection: please cite D. Goldhahn, T. Eckart and U. Quasthoff, "Building Large Monolingual Dictionaries at the Leipzig Corpora Collection: From 100 to 200 Languages", in Proceedings of the 8th International Language Resources and Evaluation Conference (LREC 2012).
