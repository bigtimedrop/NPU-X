#include <jni.h>
#include <android/NeuralNetworks.h>

#include <chrono>
#include <cmath>
#include <cstdio>
#include <string>

namespace {

jstring nnapiError(JNIEnv* env, const char* stage, int status) {
    char buffer[160];
    std::snprintf(
        buffer,
        sizeof(buffer),
        "NNAPI ERROR: %s | code=%d",
        stage,
        status
    );
    return env->NewStringUTF(buffer);
}

} // namespace

extern "C" JNIEXPORT jstring JNICALL
Java_com_npux_app_MainActivity_runNnapiInference(
        JNIEnv* env,
        jobject /* this */,
        jint deviceIndex) {
    if (deviceIndex < 0) {
        return nnapiError(env, "getDevice(index)", ANEURALNETWORKS_BAD_DATA);
    }

    ANeuralNetworksDevice* device = nullptr;
    int status = ANeuralNetworks_getDevice(static_cast<uint32_t>(deviceIndex), &device);
    if (status != ANEURALNETWORKS_NO_ERROR || !device) {
        return nnapiError(env, "getDevice", status);
    }

    ANeuralNetworksModel* model = nullptr;
    status = ANeuralNetworksModel_create(&model);
    if (status != ANEURALNETWORKS_NO_ERROR || !model) {
        return nnapiError(env, "Model_create", status);
    }

    uint32_t dimIn[] = {1, 4};
    uint32_t dimWeights[] = {2, 4};
    uint32_t dimBias[] = {2};
    uint32_t dimOut[] = {1, 2};

    ANeuralNetworksOperandType opIn = {
        ANEURALNETWORKS_TENSOR_FLOAT32, 2, dimIn, 0.0f, 0
    };
    ANeuralNetworksOperandType opWeights = {
        ANEURALNETWORKS_TENSOR_FLOAT32, 2, dimWeights, 0.0f, 0
    };
    ANeuralNetworksOperandType opBias = {
        ANEURALNETWORKS_TENSOR_FLOAT32, 1, dimBias, 0.0f, 0
    };
    // A scalar has no dimensions; nullptr is the NNAPI representation.
    ANeuralNetworksOperandType opActivation = {
        ANEURALNETWORKS_INT32, 0, nullptr, 0.0f, 0
    };
    ANeuralNetworksOperandType opOut = {
        ANEURALNETWORKS_TENSOR_FLOAT32, 2, dimOut, 0.0f, 0
    };

    const ANeuralNetworksOperandType* operands[] = {
        &opIn, &opWeights, &opBias, &opActivation, &opOut
    };
    const char* operandStages[] = {
        "Model_addOperand(input)",
        "Model_addOperand(weights)",
        "Model_addOperand(bias)",
        "Model_addOperand(activation)",
        "Model_addOperand(output)"
    };
    for (uint32_t i = 0; i < 5; ++i) {
        status = ANeuralNetworksModel_addOperand(model, operands[i]);
        if (status != ANEURALNETWORKS_NO_ERROR) {
            ANeuralNetworksModel_free(model);
            return nnapiError(env, operandStages[i], status);
        }
    }

    const float weights[8] = {
        0.5f, 0.5f, 0.5f, 0.5f,
        1.0f, 1.0f, 1.0f, 1.0f
    };
    const float bias[2] = {0.1f, 0.2f};
    const int32_t activation = ANEURALNETWORKS_FUSED_NONE;
    const struct {
        uint32_t index;
        const void* data;
        size_t length;
        const char* stage;
    } values[] = {
        {1, weights, sizeof(weights), "Model_setOperandValue(weights)"},
        {2, bias, sizeof(bias), "Model_setOperandValue(bias)"},
        {3, &activation, sizeof(activation), "Model_setOperandValue(activation)"}
    };
    for (const auto& value : values) {
        status = ANeuralNetworksModel_setOperandValue(
            model, value.index, value.data, value.length
        );
        if (status != ANEURALNETWORKS_NO_ERROR) {
            ANeuralNetworksModel_free(model);
            return nnapiError(env, value.stage, status);
        }
    }

    const uint32_t opInputs[] = {0, 1, 2, 3};
    const uint32_t opOutputs[] = {4};
    status = ANeuralNetworksModel_addOperation(
        model,
        ANEURALNETWORKS_FULLY_CONNECTED,
        4,
        opInputs,
        1,
        opOutputs
    );
    if (status != ANEURALNETWORKS_NO_ERROR) {
        ANeuralNetworksModel_free(model);
        return nnapiError(env, "Model_addOperation(FULLY_CONNECTED)", status);
    }

    const uint32_t modelInputs[] = {0};
    const uint32_t modelOutputs[] = {4};
    status = ANeuralNetworksModel_identifyInputsAndOutputs(
        model, 1, modelInputs, 1, modelOutputs
    );
    if (status != ANEURALNETWORKS_NO_ERROR) {
        ANeuralNetworksModel_free(model);
        return nnapiError(env, "Model_identifyInputsAndOutputs", status);
    }

    status = ANeuralNetworksModel_finish(model);
    if (status != ANEURALNETWORKS_NO_ERROR) {
        ANeuralNetworksModel_free(model);
        return nnapiError(env, "Model_finish", status);
    }

    bool supportedOperations[1] = {false};
    status = ANeuralNetworksModel_getSupportedOperationsForDevices(
        model, &device, 1, supportedOperations
    );
    if (status != ANEURALNETWORKS_NO_ERROR) {
        ANeuralNetworksModel_free(model);
        return nnapiError(env, "Model_getSupportedOperationsForDevices", status);
    }
    if (!supportedOperations[0]) {
        ANeuralNetworksModel_free(model);
        return env->NewStringUTF("UNSUPPORTED: FULLY_CONNECTED operation");
    }

    const auto compileStart = std::chrono::steady_clock::now();
    ANeuralNetworksCompilation* compilation = nullptr;
    status = ANeuralNetworksCompilation_createForDevices(
        model, &device, 1, &compilation
    );
    if (status != ANEURALNETWORKS_NO_ERROR || !compilation) {
        if (compilation) {
            ANeuralNetworksCompilation_free(compilation);
        }
        ANeuralNetworksModel_free(model);
        return nnapiError(env, "Compilation_createForDevices", status);
    }
    status = ANeuralNetworksCompilation_finish(compilation);
    const auto compileEnd = std::chrono::steady_clock::now();
    if (status != ANEURALNETWORKS_NO_ERROR) {
        if (compilation) {
            ANeuralNetworksCompilation_free(compilation);
        }
        ANeuralNetworksModel_free(model);
        return nnapiError(env, "Compilation_finish", status);
    }
    const double compileMs = std::chrono::duration<double, std::milli>(
        compileEnd - compileStart
    ).count();

    const float inputData[4] = {1.0f, 2.0f, 3.0f, 4.0f};
    float outputData[2] = {0.0f, 0.0f};
    const auto execStart = std::chrono::steady_clock::now();
    ANeuralNetworksExecution* execution = nullptr;
    status = ANeuralNetworksExecution_create(compilation, &execution);
    if (status == ANEURALNETWORKS_NO_ERROR) {
        status = ANeuralNetworksExecution_setInput(
            execution, 0, nullptr, inputData, sizeof(inputData)
        );
    }
    if (status == ANEURALNETWORKS_NO_ERROR) {
        status = ANeuralNetworksExecution_setOutput(
            execution, 0, nullptr, outputData, sizeof(outputData)
        );
    }
    if (status == ANEURALNETWORKS_NO_ERROR) {
        status = ANeuralNetworksExecution_compute(execution);
    }
    const auto execEnd = std::chrono::steady_clock::now();

    if (execution) {
        ANeuralNetworksExecution_free(execution);
    }
    ANeuralNetworksCompilation_free(compilation);
    ANeuralNetworksModel_free(model);

    if (status != ANEURALNETWORKS_NO_ERROR) {
        return nnapiError(env, "Execution", status);
    }

    const double execMs = std::chrono::duration<double, std::milli>(
        execEnd - execStart
    ).count();
    const bool valid = std::abs(outputData[0] - 5.1f) < 0.01f &&
                       std::abs(outputData[1] - 10.2f) < 0.01f;

    char report[256];
    std::snprintf(
        report,
        sizeof(report),
        "%s | Compilation: %.2f ms | Inference: %.3f ms | Output: [%.3f, %.3f]",
        valid ? "PASSED" : "DIVERGENT",
        compileMs,
        execMs,
        outputData[0],
        outputData[1]
    );
    return env->NewStringUTF(report);
}
