package com.vox.stt.engine

/**
 * Process-wide singleton holder for heavy native ASR engines.
 * Sharing instances across MainActivity/VoxViewModel, VoxOverlayService, and VoxImeService
 * avoids loading duplicate ONNX/TinyASR weights into RAM and keeps floating-mic dictation instant.
 */
object EngineHolder {
    val whisperEngine: WhisperEngine by lazy { WhisperEngine() }
    val tinyAsrEngine: TinyAsrEngine by lazy { TinyAsrEngine() }
    val cloudEngine: CloudSpeechEngine by lazy { CloudSpeechEngine() }
}
