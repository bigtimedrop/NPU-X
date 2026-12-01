# NPU-X

NPU-X is an experimental Android application for investigating AI
acceleration hardware on Qualcomm-based devices.

The project was created with a practical objective: identify the
device's AI/NPU infrastructure and, ultimately, verify whether a local
neural-network inference can actually be executed on the Qualcomm
Hexagon/HTP rather than falling back to the CPU or GPU.

## Current status

### v0.3.1 — Interface de assistente local

The application now opens on an assistant interface with device status,
conversation guidance, and direct tools for local model execution and NNAPI
diagnostics. The model execution screen remains the place to select a
`.litertlm` file and run it on CPU or GPU.

The v0.3.1 assistant routes requests for model execution, device status, and
NNAPI diagnostics to the corresponding in-app tools. It does not claim to be
a model-backed chat until a local model has been selected and initialized.

### v0.1 --- Initial working APK

The first version successfully builds directly on the target POCO X5 Pro
5G using Termux and runs as an Android APK.

Current diagnostic information includes:

-   Device model
-   Manufacturer
-   Android version
-   SDK level
-   Hardware identifier
-   Board/codename

Example target device:

-   Device: POCO X5 Pro 5G
-   Model: `22101320G`
-   SoC: Snapdragon 778G / SM7325
-   Board: `redwood`
-   Android: 14
-   Hardware: `qcom`

## Roadmap

The project is intentionally being developed in stages.

``` text
Device identification
        ↓
Android AI capability detection
        ↓
NNAPI / Qualcomm runtime investigation
        ↓
NNAPI inference validation
        ↓
LiteRT-LM local inference (CPU/GPU)
        ↓
Qualcomm NPU model/runtime compatibility
        ↓
Small local LLM on a supported NPU
        ↓
Local chatbot
```

The most important milestone is not simply detecting Qualcomm libraries
or reporting that an NPU exists. The goal is to perform an actual
inference and establish which hardware/backend executed it.

The current target phone is a POCO X5 Pro 5G with Snapdragon 778G (SM7325).
The v0.3.0 LiteRT-LM screen provides CPU and GPU experiments. Qualcomm NPU
support remains a separate compatibility task because it requires a matching
runtime and a model prepared for the target SoC.

The current LiteRT-LM screen has no NPU backend option. CPU/GPU selection there
does not test Hexagon/HTP. The separate NNAPI diagnostic can still request the
reported Qualcomm NNAPI device, but that result is not proof that LiteRT-LM
uses the NPU.

## Development environment

The project is currently built directly on Android using Termux.

Relevant components:

-   Android SDK
-   Gradle 8.7
-   Android Gradle Plugin 8.6.1
-   Kotlin
-   Java 21
-   ARM64 AAPT2 supplied by Termux

Because the development environment is ARM64, the standard x86-64 AAPT2
distributed through the Android SDK cannot be executed natively. NPU-X
therefore uses the ARM64 AAPT2 provided by Termux.

## Project structure

``` text
NPU-X/
├── app/
│   ├── build.gradle
│   └── src/
│       └── main/
│           ├── AndroidManifest.xml
│           ├── java/
│           │   └── com/npux/app/
│           │       └── MainActivity.kt
│           └── res/
│               └── values/
│                   └── styles.xml
├── build.gradle
├── settings.gradle
├── gradle.properties
├── gradlew
├── gradlew.bat
├── gradle/
│   └── wrapper/
└── .gitignore
```

## Building

From the project directory:

``` bash
./gradlew assembleDebug
```

The resulting APK is generated at:

``` text
app/build/outputs/apk/debug/app-debug.apk
```

To clean the project:

``` bash
./gradlew clean
```

## Installation

With ADB available:

``` bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

The `-r` option reinstalls the application while preserving its existing
application data.

## Validating NNAPI inference

The current diagnostic builds a small Fully Connected model, requests
compilation for each enumerated NNAPI device, runs one inference, and checks
that the output is approximately `[5.1, 10.2]`. The app reports the stage and
NNAPI status code when model creation, compilation, or execution fails.

Interpret the per-device result as follows:

- `PASSED`: inference returned the expected values on the requested NNAPI
  device.
- `DIVERGENT`: inference completed, but the output did not match the expected
  values.
- `UNSUPPORTED`: the device does not support the model operation.
- `NNAPI ERROR: <stage> | code=<n>`: the named NNAPI call failed; use the stage
  and status code to localize the failure.

Device enumeration and a successful build alone do not establish which
physical processor executed an operation. To investigate Qualcomm HTP/NPU
execution, record the NNAPI device name and type alongside the device model,
Android version, and per-device result. Treat a successful result as evidence
for that NNAPI target, and corroborate the underlying backend with device or
vendor runtime diagnostics before claiming HTP execution.

## v0.3.0: LiteRT-LM local model test

The app now has a separate LiteRT-LM 0.18.1 screen for trying a local
`.litertlm` model through CPU or GPU. The model is intentionally kept outside
the APK.

1. Obtain a `.litertlm` model compatible with LiteRT-LM 0.18.1 and the chosen
   backend. Check the model card for its runtime and hardware requirements.
2. Build and install the APK using the commands above.
3. Open **Abrir teste de LLM local (LiteRT-LM)**, select the model file, choose
   CPU or GPU, and initialize the runtime. This screen does not provide an NPU
   option.
4. Send a short prompt and record the selected backend, model, device, and
   result. Initialization and generation run off the UI thread.

The selected model is copied to the app's private storage because LiteRT-LM
accepts a filesystem path. Allow enough free space for both the original model
and the app copy. The LiteRT-LM NPU option is not enabled in this phase: the
official sample currently lists newer Snapdragon chipsets and requires a
SoC-matched model and native runtime libraries. The NNAPI `qti-default` test
remains available on the POCO as a separate diagnostic.

### Next phase: controlled backend evaluation

1. Establish a repeatable CPU baseline: fixed model, prompt set, warm-up,
   generation duration, output length, and device temperature/power context.
2. Run the same workload on GPU and compare latency, tokens per second,
   failures, memory use, and thermal behavior with the CPU baseline.
3. Export each run as structured results with device, Android, runtime, model,
   backend requested, and backend confirmation where available.
4. Only after isolated runs are stable, evaluate parallel runs. Compare two
   independent engines (CPU+GPU) against sequential runs, with bounded model
   loading and a stop/cancel path. Track total throughput and per-request
   latency separately because shared memory, GPU contention, and heat can
   make simultaneous runs slower or less representative.

Parallel evaluation is feasible as an experiment, but sequential measurements
should provide the initial baseline. Before adding concurrent engines, confirm
that LiteRT-LM supports concurrent independent engines on the target device.
Do not attribute an NPU result to this screen until it offers an explicit NPU
backend and the hardware execution is independently confirmed.

### Próximas etapas da linha v0.3

1. Persist the selected model and execution settings between launches.
2. Add execution metrics to the model screen: startup time, first-token
   latency, generation duration, and tokens per second when available.
3. Make assistant tools report structured results that can be copied or
   exported for CPU/GPU comparisons.
4. Add a benchmark queue for sequential CPU and GPU runs before testing
   concurrent engines.
5. Investigate an explicit Qualcomm-compatible NPU runtime separately from
   LiteRT-LM CPU/GPU execution.

## Git

Generated build files and APKs are ignored by Git.

The Gradle wrapper itself is intentionally tracked:

``` text
gradlew
gradlew.bat
gradle/wrapper/
```

Stable versions can be marked with Git tags such as:

``` bash
git tag v0.1
git push origin v0.1
```

APK binaries can be distributed through GitHub Releases instead of being
stored in the Git history.

## Why NPU-X?

Modern Qualcomm SoCs contain dedicated AI acceleration hardware, but the
presence of hardware or vendor libraries alone does not prove that an
application can use it.

NPU-X exists to investigate that complete path on real Android hardware:

``` text
Application
    ↓
Android / Qualcomm AI API
    ↓
Runtime / Driver
    ↓
Hexagon HTP
    ↓
AI inference
```

The project will favor measurable hardware tests over assumptions based
only on device specifications.

## Disclaimer

NPU-X is an experimental research and learning project. Hardware
acceleration support depends on the device, Android version, vendor
implementation, drivers, and available runtime APIs.

No claim of NPU execution should be made until an actual inference test
provides sufficient evidence.

## License

License not yet defined.
