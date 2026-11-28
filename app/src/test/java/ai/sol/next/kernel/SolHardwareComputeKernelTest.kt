/*
 * Copyright (c) 2026 重阳 (Chongyang) — Sol Next Project
 * Licensed under the Apache License, Version 2.0 (see LICENSE and NOTICE).
 */

package ai.sol.next.kernel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class SolHardwareComputeKernelTest {

    @Test
    fun probeProfileAndBenchmarkJsonWorkCleanlyInJvmFallback() {
        val profile = SolHardwareComputeRouter.probeProfile(forceRefresh = true)
        assertTrue(profile.cpuIsa.activeQ8Tier.isNotBlank())
        assertTrue(profile.routingFrame.isNotBlank())
        assertTrue(profile.routingMatmul.isNotBlank())
        assertTrue(profile.routingNeural.isNotBlank())

        val summary = SolHardwareComputeRouter.formatSummaryLine(profile)
        assertTrue("Summary must contain ISA and GPU tags: $summary", summary.contains("ISA=") && summary.contains("GPU="))

        val benchJson = SolHardwareComputeRouter.runOnDeviceBenchmarkJson()
        assertTrue(benchJson.startsWith("{") && benchJson.endsWith("}"))
        assertTrue(benchJson.contains("\"benchmarks\""))
        assertTrue(benchJson.contains("\"q8Gemv512\""))
        assertTrue(benchJson.contains("\"hardware\""))
    }

    @Test
    fun parsesFullSnapdragonVulkanNnapiQnnProfileAndRoutesSmartly() {
        val flagshipJson = """
            {
              "kernelVersion": 600,
              "cpuIsa": {
                "aarch64": true,
                "neon": true,
                "dotprod": true,
                "i8mm": true,
                "fp16": true,
                "sve2": false,
                "activeQ8Tier": "ARMv8.6-I8MM(smmla)+DotProd(sdot)"
              },
              "vulkan": {
                "available": true,
                "isHardwareGpu": true,
                "pipelinesReady": true,
                "deviceName": "Adreno (TM) 750",
                "deviceType": "integrated_gpu",
                "apiVersion": "1.3.268",
                "maxWorkgroupInvocations": 1024,
                "maxWorkgroupSize": [1024, 1024, 64],
                "subgroupSize": 64,
                "subgroupCompute": true,
                "spirvBytes": [5496, 5044, 3860]
              },
              "opencl": {
                "available": true,
                "libraryPath": "/vendor/lib64/libOpenCL.so",
                "platformName": "QUALCOMM Snapdragon(TM)",
                "deviceName": "QUALCOMM Adreno(TM) 750",
                "vendor": "QUALCOMM",
                "computeUnits": 6,
                "version": "OpenCL 3.0 Adreno"
              },
              "nnapi": {
                "npuReady": true,
                "npuExecutionVerified": true,
                "npuSelfTestUs": 180,
                "accelerators": ["qti-htp", "qti-dsp"],
                "gpus": ["qti-gpu"],
                "cpus": ["nnapi-reference"]
              },
              "qnn": {
                "htpAvailable": true,
                "htpPath": "/vendor/lib64/libQnnHtp.so",
                "htpProviderSymbol": true,
                "systemAvailable": true,
                "systemPath": "/vendor/lib64/libQnnSystem.so",
                "cdsprpcAvailable": true,
                "cdsprpcPath": "/vendor/lib64/libcdsprpc.so"
              },
              "routing": {
                "frame": "Vulkan1.1-Compute(>=720p)+ARM64-NEON-ASM(<720p)",
                "matmul": "Vulkan1.1-Tiled-Q8(large)+ARM64-SIMD-ASM(small)",
                "neural": "NNAPI-Hardware-NPU(FP16)+ARM64-NEON-ASM"
              }
            }
        """.trimIndent()

        val p = SolHardwareComputeRouter.parseProfileJson(flagshipJson, nativeLoaded = true)
        assertEquals(600, p.kernelVersion)
        assertTrue(p.cpuIsa.i8mm && p.cpuIsa.dotprod && p.cpuIsa.neon && !p.cpuIsa.sve2)
        assertTrue(p.vulkan.isHardwareGpu && p.vulkan.pipelinesReady)
        assertEquals("Adreno (TM) 750", p.vulkan.deviceName)
        assertEquals(64, p.vulkan.subgroupSize)
        assertEquals(listOf(5496, 5044, 3860), p.vulkan.spirvBytes)
        assertTrue(p.opencl.available && p.opencl.computeUnits == 6)
        assertTrue(p.nnapi.npuReady && p.nnapi.npuExecutionVerified)
        assertEquals(listOf("qti-htp", "qti-dsp"), p.nnapi.accelerators)
        assertTrue(p.qnn.htpAvailable && p.qnn.htpProviderSymbol && p.qnn.cdsprpcAvailable)

        // Frame routing: small 200x200 ROI stays on ARM64 NEON ASM (0 submit latency); 1080x2400 offloads to Vulkan GPU
        assertEquals(
            SolHardwareComputeRouter.ComputeTier.ARM64_NEON_ASM,
            SolHardwareComputeRouter.selectFrameTier(200, 200, p),
        )
        assertEquals(
            SolHardwareComputeRouter.ComputeTier.VULKAN_GPU,
            SolHardwareComputeRouter.selectFrameTier(1080, 2400, p),
        )

        // Matmul routing: small 64x1x64 GEMV stays on I8MM/DotProd ASM; large 128x32x256 GEMM offloads to Vulkan GPU
        assertEquals(
            SolHardwareComputeRouter.ComputeTier.ARM64_I8MM_DOTPROD_ASM,
            SolHardwareComputeRouter.selectMatmulTier(64, 1, 64, p),
        )
        assertEquals(
            SolHardwareComputeRouter.ComputeTier.VULKAN_GPU,
            SolHardwareComputeRouter.selectMatmulTier(128, 32, 256, p),
        )

        // Neural layer routing: micro 8x8 SwiGLU stays on CPU ASM; large 64x64 linear layer dispatches to NNAPI NPU
        assertEquals(
            SolHardwareComputeRouter.ComputeTier.ARM64_I8MM_DOTPROD_ASM,
            SolHardwareComputeRouter.selectNeuralTier(8, 8, p),
        )
        assertEquals(
            SolHardwareComputeRouter.ComputeTier.NPU_NNAPI,
            SolHardwareComputeRouter.selectNeuralTier(64, 64, p),
        )

        // Software Vulkan (SwiftShader: isHardwareGpu=false) MUST NOT receive GPU offloads
        val swiftShader = p.copy(
            cpuIsa = p.cpuIsa.copy(sve2 = true),
            vulkan = p.vulkan.copy(isHardwareGpu = false, deviceType = "cpu_software"),
            nnapi = p.nnapi.copy(npuExecutionVerified = false),
        )
        assertEquals(
            SolHardwareComputeRouter.ComputeTier.ARM64_SVE2_ASM,
            SolHardwareComputeRouter.selectFrameTier(1080, 2400, swiftShader),
        )
        assertEquals(
            SolHardwareComputeRouter.ComputeTier.ARM64_SVE2_ASM,
            SolHardwareComputeRouter.selectMatmulTier(256, 32, 256, swiftShader),
        )
        assertEquals(
            SolHardwareComputeRouter.ComputeTier.ARM64_SVE2_ASM,
            SolHardwareComputeRouter.selectNeuralTier(128, 128, swiftShader),
        )
    }

    @Test
    fun quantizedInt8GemvAndSymmetricQuantizationProduceExactResults() {
        val rows = 4
        val cols = 6
        val weightsF32 = arrayOf(
            floatArrayOf(1.0f, -0.5f, 0.25f, 0.75f, -1.0f, 0.5f),
            floatArrayOf(-0.2f, 0.8f, -0.4f, 0.1f, 0.6f, -0.9f),
            floatArrayOf(0.0f, 0.0f, 1.0f, 0.0f, 0.0f, 0.0f),
            floatArrayOf(-1.2f, -0.6f, 0.3f, 0.9f, -0.3f, 1.2f),
        )
        val inputF32 = floatArrayOf(0.5f, -0.75f, 1.0f, 0.25f, -0.5f, 0.8f)

        val (xQ8, xScale) = SolHardwareComputeRouter.quantizeF32ToI8(inputF32)
        val wQ8 = ByteArray(rows * cols)
        val scales = FloatArray(rows)
        for (r in 0 until rows) {
            val (rq, rs) = SolHardwareComputeRouter.quantizeF32ToI8(weightsF32[r])
            rq.copyInto(wQ8, destinationOffset = r * cols)
            scales[r] = rs * xScale
        }

        val actual = SolHardwareComputeRouter.quantizedGemv(wQ8, xQ8, scales, rows, cols)
        assertEquals(rows, actual.size)

        for (r in 0 until rows) {
            var expected = 0f
            for (c in 0 until cols) {
                expected += weightsF32[r][c] * inputF32[c]
            }
            assertTrue(
                "Row $r mismatch: expected=$expected actual=${actual[r]}",
                abs(expected - actual[r]) < 0.05f,
            )
        }

        // Edge case: extreme -128 * -128 signed int8 product must never wrap or throw
        val extW = ByteArray(16) { (-128).toByte() }
        val extX = ByteArray(16) { (-128).toByte() }
        val extOut = SolHardwareComputeRouter.quantizedGemv(extW, extX, floatArrayOf(1f), 1, 16)
        assertEquals(16 * 16384f, extOut[0], 1e-2f)

        // Guard invalid inputs safely
        assertEquals(0, SolHardwareComputeRouter.quantizedGemv(ByteArray(4), ByteArray(4), FloatArray(1), 0, 4).size)
        assertEquals(0, SolHardwareComputeRouter.quantizedGemv(ByteArray(4), ByteArray(4), FloatArray(1), 4, 4).size)
    }

    @Test
    fun cosineSimilarityHandlesIdenticalOrthogonalOppositeAndDegenerateVectors() {
        val a = floatArrayOf(1f, 2f, 3f, 4f, -1f, -2f, 0.5f, 1.5f)
        val negA = FloatArray(a.size) { -a[it] }
        val ortho1 = floatArrayOf(1f, 0f, 0f, 0f)
        val ortho2 = floatArrayOf(0f, 1f, 0f, 0f)

        assertEquals(1.0f, SolHardwareComputeRouter.cosineSimilarity(a, a), 1e-5f)
        assertEquals(-1.0f, SolHardwareComputeRouter.cosineSimilarity(a, negA), 1e-5f)
        assertEquals(0.0f, SolHardwareComputeRouter.cosineSimilarity(ortho1, ortho2), 1e-5f)
        assertEquals(0.0f, SolHardwareComputeRouter.cosineSimilarity(FloatArray(0), FloatArray(0)), 1e-5f)
        assertEquals(0.0f, SolHardwareComputeRouter.cosineSimilarity(FloatArray(4), a), 1e-5f)

        // Malformed JSON fallback never throws
        val bad = SolHardwareComputeRouter.parseProfileJson("not-json", nativeLoaded = false)
        assertFalse(bad.vulkan.available)
        assertEquals(SolHardwareComputeRouter.ComputeTier.JVM_FALLBACK, SolHardwareComputeRouter.selectFrameTier(1080, 2400, bad))
    }
}
