#include <jni.h>
#include <android/NeuralNetworks.h>
#include <chrono>
#include <cmath>
#include <cstdio>
#include <string>

namespace {

std::string buildTokenPreview(bool valid, float out0, float out1, double stepsPerSec) {
    if (!valid) {
        return "[<err_val> <check_out>]";
    }
    char tokBuf[128];
    std::snprintf(
        tokBuf,
        sizeof(tokBuf),
        "[tok_fc_ok %.2f %.2f %.0f_tps]",
        out0,
        out1,
        stepsPerSec
    );
    return std::string(tokBuf);
}

} // namespace

extern "C" JNIEXPORT jstring JNICALL
Java_com_npux_app_MainActivity_runNnapiInference(
        JNIEnv* env,
        jobject /* this */,
        jint deviceIndex) {

    // [C] C++ localiza dispositivo NNAPI
    ANeuralNetworksDevice* device = nullptr;
    if (ANeuralNetworks_getDevice(static_cast<uint32_t>(deviceIndex), &device) != ANEURALNETWORKS_NO_ERROR || !device) {
        return env->NewStringUTF("Erro: dispositivo NNAPI nao localizado");
    }

    // [D] Cria modelo Fully Connected: [1, 4] x [2, 4]^T + [2] -> [1, 2]
    ANeuralNetworksModel* model = nullptr;
    if (ANeuralNetworksModel_create(&model) != ANEURALNETWORKS_NO_ERROR || !model) {
        return env->NewStringUTF("Erro: falha ao criar modelo Fully Connected");
    }

    uint32_t dimIn[] = {1, 4};
    uint32_t dimWeights[] = {2, 4};
    uint32_t dimBias[] = {2};
    uint32_t dimOut[] = {1, 2};
    uint32_t dimScalar[] = {};

    ANeuralNetworksOperandType opIn  = {ANEURALNETWORKS_TENSOR_FLOAT32, 2, dimIn, 0.0f, 0};
    ANeuralNetworksOperandType opW   = {ANEURALNETWORKS_TENSOR_FLOAT32, 2, dimWeights, 0.0f, 0};
    ANeuralNetworksOperandType opB   = {ANEURALNETWORKS_TENSOR_FLOAT32, 1, dimBias, 0.0f, 0};
    ANeuralNetworksOperandType opAct = {ANEURALNETWORKS_INT32, 0, dimScalar, 0.0f, 0};
    ANeuralNetworksOperandType opOut = {ANEURALNETWORKS_TENSOR_FLOAT32, 2, dimOut, 0.0f, 0};

    ANeuralNetworksModel_addOperand(model, &opIn);
    ANeuralNetworksModel_addOperand(model, &opW);
    ANeuralNetworksModel_addOperand(model, &opB);
    ANeuralNetworksModel_addOperand(model, &opAct);
    ANeuralNetworksModel_addOperand(model, &opOut);

    float weights[8] = {0.5f, 0.5f, 0.5f, 0.5f,  1.0f, 1.0f, 1.0f, 1.0f};
    float bias[2] = {0.1f, 0.2f};
    int32_t activation = ANEURALNETWORKS_FUSED_NONE;

    ANeuralNetworksModel_setOperandValue(model, 1, weights, sizeof(weights));
    ANeuralNetworksModel_setOperandValue(model, 2, bias, sizeof(bias));
    ANeuralNetworksModel_setOperandValue(model, 3, &activation, sizeof(activation));

    uint32_t opInputs[] = {0, 1, 2, 3};
    uint32_t opOutputs[] = {4};
    ANeuralNetworksModel_addOperation(model, ANEURALNETWORKS_FULLY_CONNECTED, 4, opInputs, 1, opOutputs);

    uint32_t modelInputs[] = {0};
    uint32_t modelOutputs[] = {4};
    ANeuralNetworksModel_identifyInputsAndOutputs(model, 1, modelInputs, 1, modelOutputs);

    if (ANeuralNetworksModel_finish(model) != ANEURALNETWORKS_NO_ERROR) {
        ANeuralNetworksModel_free(model);
        return env->NewStringUTF("Erro: falha ao finalizar modelo");
    }

    // [E -> F] Verifica operações suportadas -> [G] Exibe erro de compatibilidade
    bool supported = false;
    if (ANeuralNetworksModel_getSupportedOperationsForDevices(model, &device, 1, &supported) != ANEURALNETWORKS_NO_ERROR || !supported) {
        ANeuralNetworksModel_free(model);
        return env->NewStringUTF("Compatibilidade: FALHA (operacao nao suportada no dispositivo)");
    }

    // [H -> I] Compila para dispositivo -> [J] Exibe erro de compilação
    auto tCompileStart = std::chrono::high_resolution_clock::now();
    ANeuralNetworksCompilation* compilation = nullptr;
    if (ANeuralNetworksCompilation_createForDevices(model, &device, 1, &compilation) != ANEURALNETWORKS_NO_ERROR ||
        ANeuralNetworksCompilation_finish(compilation) != ANEURALNETWORKS_NO_ERROR) {
        if (compilation) {
            ANeuralNetworksCompilation_free(compilation);
        }
        ANeuralNetworksModel_free(model);
        return env->NewStringUTF("Compilacao: ERRO ao compilar modelo para o dispositivo");
    }
    auto tCompileEnd = std::chrono::high_resolution_clock::now();
    double compileMs = std::chrono::duration<double, std::milli>(tCompileEnd - tCompileStart).count();

    // [K] Executa inferência
    float inputData[4] = {1.0f, 2.0f, 3.0f, 4.0f};
    float outputData[2] = {0.0f, 0.0f};

    auto tExecStart = std::chrono::high_resolution_clock::now();
    ANeuralNetworksExecution* execution = nullptr;
    int execStatus = ANEURALNETWORKS_OP_FAILED;
    if (ANeuralNetworksExecution_create(compilation, &execution) == ANEURALNETWORKS_NO_ERROR) {
        ANeuralNetworksExecution_setInput(execution, 0, nullptr, inputData, sizeof(inputData));
        ANeuralNetworksExecution_setOutput(execution, 0, nullptr, outputData, sizeof(outputData));
        execStatus = ANeuralNetworksExecution_compute(execution);
        ANeuralNetworksExecution_free(execution);
    }
    auto tExecEnd = std::chrono::high_resolution_clock::now();
    double execMs = std::chrono::duration<double, std::milli>(tExecEnd - tExecStart).count();

    ANeuralNetworksCompilation_free(compilation);
    ANeuralNetworksModel_free(model);

    if (execStatus != ANEURALNETWORKS_NO_ERROR) {
        return env->NewStringUTF("Inferencia: ERRO durante execucao");
    }

    // [L] Valida resultado (esperado: [5.1, 10.2])
    bool valid = (std::abs(outputData[0] - 5.1f) < 0.01f) && (std::abs(outputData[1] - 10.2f) < 0.01f);
    double stepsPerSec = (execMs > 0.0) ? (1000.0 / execMs) : 0.0;
    std::string tokenOut = buildTokenPreview(valid, outputData[0], outputData[1], stepsPerSec);

    // [M] Mede tempo e exibe relatório
    char report[320];
    std::snprintf(
        report,
        sizeof(report),
        "Compilacao: %.2f ms | Execucao: %.3f ms\n"
        "   Validacao: %s | Saida: [%.2f, %.2f]\n"
        "   Tokens (sim.): %s",
        compileMs,
        execMs,
        valid ? "VALIDO" : "DIVERGENTE",
        outputData[0],
        outputData[1],
        tokenOut.c_str()
    );

    return env->NewStringUTF(report);
}