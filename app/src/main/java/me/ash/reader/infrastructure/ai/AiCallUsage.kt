package me.ash.reader.infrastructure.ai

/**
 * T4 (SPEC-TRIAGE-v1) — normalized token & USD cost accounting returned by
 * OpenRouter (or OpenAI-compatible endpoints) for one AI or Jev call.
 */
data class AiCallUsage(
    val tokensIn: Int = 0,
    val tokensOut: Int = 0,
    val costUsd: Double = 0.0,
)
