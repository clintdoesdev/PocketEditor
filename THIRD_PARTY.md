# Third-party work in Pocket Editor

Pocket Editor stands on some generous open work. The full licence texts are in [`licenses`](licenses).

## Shaders

The transitions are adapted from the [GL Transitions](https://github.com/gl-transitions/gl-transitions) collection, MIT licence. The author of each one is recorded in the `by` field in [`transitions.json`](app/src/main/assets/shaders/transitions.json).

## Models

| Model | Used for | By | Licence |
| --- | --- | --- | --- |
| [Parakeet TDT-CTC 110M](https://huggingface.co/nvidia/parakeet-tdt_ctc-110m) | English captions | NVIDIA | CC BY 4.0 |
| [Omnilingual ASR 300M CTC](https://github.com/facebookresearch/omnilingual-asr) | Captions in other languages | Meta | Apache 2.0 |
| [DPDFNet 2, 48 kHz](https://huggingface.co/Ceva-IP/DPDFNet) | Noise removal | Ceva | Apache 2.0 |
| [Selfie segmenter](https://ai.google.dev/edge/mediapipe/solutions/vision/image_segmenter) | Background removal | Google | Apache 2.0 |

The speech and noise models are downloaded by the app from Hugging Face the first time they are needed. Parakeet and Omnilingual ASR are used as 8-bit ONNX conversions made by [OpenVoiceOS](https://huggingface.co/OpenVoiceOS-Model-Exports) and the [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) project. The selfie segmenter ships with the app, converted to ONNX.

## Fonts

| Font | Copyright | Licence |
| --- | --- | --- |
| Anton | Copyright 2020 The Anton Project Authors (https://github.com/googlefonts/AntonFont.git) | OFL 1.1 |
| Archivo Black | Copyright 2017 The Archivo Black Project Authors (https://github.com/Omnibus-Type/ArchivoBlack) | OFL 1.1 |
| Bangers | Copyright 2010 The Bangers Project Authors (https://github.com/googlefonts/bangers) | OFL 1.1 |
| Bebas Neue | Copyright 2019 The Bebas Neue Project Authors (https://github.com/dharmatype/Bebas-Neue) | OFL 1.1 |
| Big Shoulders Display | Copyright 2019 The Big Shoulders Project Authors (https://github.com/xotypeco/big_shoulders) | OFL 1.1 |
| Bowlby One | Copyright (c) 2011 by vernon adams (vern@newtypography.co.uk), with Reserved Font Names "Bowlby" "Bowlby One" and "Bowlby One SC" | OFL 1.1 |
| Bungee | Copyright 2023 The Bungee Project Authors (https://github.com/djrrb/Bungee) | OFL 1.1 |
| Caveat Brush | Copyright 2015 Google Inc | OFL 1.1 |
| Creepster | Copyright (c) 2011, Font Diner, Inc (diner@fontdiner.com), with Reserved Font Names "Creepster" | OFL 1.1 |
| DM Serif Display | Copyright 2014 - 2017 Adobe Systems Incorporated (http://www.adobe.com/), with Reserved Font Name 'Source'. Copyright 2019 Google LLC | OFL 1.1 |
| Danfo | Copyright 2024 The Tac Project Authors (https://github.com/Afrotype/Danfo) | OFL 1.1 |
| Gloock | Copyright 2022 The Gloock Project Authors (https://github.com/duartp/gloock) | OFL 1.1 |
| Instrument Serif | Copyright 2022 The Instrument Serif Project Authors (https://github.com/Instrument/instrument-serif) | OFL 1.1 |
| Lobster | Copyright 2010 The Lobster Project Authors (https://github.com/impallari/The-Lobster-Font), with Reserved Font Name "Lobster" | OFL 1.1 |
| Luckiest Guy | Copyright (c) 2010 by Brian J. Bonislawsky DBA Astigmatic (AOETI) | Apache 2.0 |
| Mona Sans | Copyright 2022 The Mona Sans Project Authors (https://github.com/github/mona-sans), with Reserved Font Name "Mona" | OFL 1.1 |
| Monoton | Copyright (c) 2011 by vernon adams | OFL 1.1 |
| Montserrat | Copyright 2011 The Montserrat Project Authors (https://github.com/JulietaUla/Montserrat) | OFL 1.1 |
| Pacifico | Copyright 2018 The Pacifico Project Authors (https://github.com/googlefonts/Pacifico) | OFL 1.1 |
| Permanent Marker | Copyright (c) 2010 by Font Diner, Inc | Apache 2.0 |
| Poppins | Copyright 2020 The Poppins Project Authors (https://github.com/itfoundry/Poppins) | OFL 1.1 |
| Press Start 2P | Copyright 2012 The Press Start 2P Project Authors (cody@zone38.net), with Reserved Font Name "Press Start 2P" | OFL 1.1 |
| Reenie Beanie | Copyright (c) 2010 Typeco | OFL 1.1 |
| Rock Salt | Copyright (c) 2010 by Font Diner, Inc DBA Sideshow | Apache 2.0 |
| Rubik Mono One | Copyright 2015 The Rubik Project Authors (mail@hubertfischer.com) | OFL 1.1 |
| Shrikhand | Copyright (c) 2015 Jonny Pinhorn (jonpinhorn.typedesign@gmail.com) | OFL 1.1 |
| Space Mono | Copyright 2016 The Space Mono Project Authors (https://github.com/googlefonts/spacemono) | OFL 1.1 |
| Special Elite | Copyright (c) 2010 by Brian J. Bonislawsky DBA Astigmatic (AOETI) | Apache 2.0 |
| Syne | Copyright 2019 The Syne Project Authors (https://gitlab.com/bonjour-monde/fonderie/syne-typeface) | OFL 1.1 |
| Titan One | Copyright (c) 2011 Rodrigo Fuenzalida (hello@rfuenzalida.com), with Reserved Font Name "Titan One" | OFL 1.1 |
| Unbounded | Copyright 2022 The Unbounded Project Authors (https://github.com/googlefonts/unbounded) | OFL 1.1 |
| UnifrakturCook | Copyright (c) 2010 j. 'mach' wust with Reserved Font Name UnifrakturCook. Copyright (c) 2009 Peter Wiegel | OFL 1.1 |
| VT323 | Copyright 2011, The VT323 Project Authors (peter.hull@oikoi.com) | OFL 1.1 |
| Young Serif | Copyright 2023 The Young Serif Project Authors (https://github.com/noirblancrouge/YoungSerif) | OFL 1.1 |

## Icons

[Material Symbols](https://github.com/google/material-design-icons) by Google, Apache 2.0. Their outlines were converted to Compose vectors.

## Libraries

[Jetpack Compose, Activity, Lifecycle and WorkManager](https://developer.android.com/jetpack) by Google, Apache 2.0. [Kotlin, coroutines and serialization](https://kotlinlang.org) by JetBrains, Apache 2.0. [ONNX Runtime](https://github.com/microsoft/onnxruntime) by Microsoft, MIT.
