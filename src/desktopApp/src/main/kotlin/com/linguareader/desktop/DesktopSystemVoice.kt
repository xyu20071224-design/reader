package com.linguareader.desktop

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.Base64
import java.util.concurrent.TimeUnit

internal object DesktopSystemVoice {
    private val os = System.getProperty("os.name").lowercase()
    private val windows = os.startsWith("windows")
    private val mac = os.startsWith("mac") || os.startsWith("darwin")
    private val executable by lazy {
        when {
            windows -> File(System.getenv("SystemRoot") ?: "C:/Windows",
                "System32/WindowsPowerShell/v1.0/powershell.exe").takeIf(File::isFile)
            mac -> File("/usr/bin/say").takeIf(File::canExecute)
            else -> System.getenv("PATH").orEmpty().split(File.pathSeparator)
                .filter(String::isNotBlank)
                .asSequence()
                .flatMap { directory -> sequenceOf(File(directory, "espeak-ng"), File(directory, "espeak")) }
                .firstOrNull { it.isFile && it.canExecute() }
        }
    }
    val available: Boolean get() = executable != null

    fun render(text: String, voice: String, request: PlaybackRequest): ByteArray {
        val engine = executable ?: throw IOException("系统未安装可用的语音引擎")
        val dir = Files.createTempDirectory("linguareader-speech-").toFile()
        val input = File(dir, "speech.txt")
        val output = File(dir, if (mac) "speech.aiff" else "speech.wav")
        val errorOutput = File(dir, "speech.log")
        try {
            input.writeText(text, Charsets.UTF_8)
            val selectedVoice = voice.takeUnless { it.isBlank() || it.equals("default", true) }
            val command = when {
                windows -> listOf(engine.absolutePath, "-NoProfile", "-NonInteractive", "-EncodedCommand", windowsCommand)
                mac -> listOf(engine.absolutePath, "-o", output.absolutePath, "-f", input.absolutePath) +
                    selectedVoice?.let { listOf("-v", it) }.orEmpty()
                else -> listOf(engine.absolutePath, "-b", "1", "-w", output.absolutePath, "-f", input.absolutePath) +
                    selectedVoice?.let { listOf("-v", it) }.orEmpty()
            }
            val builder = ProcessBuilder(command).redirectErrorStream(true).redirectOutput(errorOutput)
            if (windows) {
                builder.environment().apply {
                    put("LINGUAREADER_SPEECH_INPUT", input.absolutePath)
                    put("LINGUAREADER_SPEECH_OUTPUT", output.absolutePath)
                    put("LINGUAREADER_SPEECH_VOICE", selectedVoice.orEmpty())
                }
            }
            val process = builder.start()
            try {
                return request.useResource({ process.destroyForcibly() }) {
                    if (!process.waitFor(90, TimeUnit.SECONDS) || process.exitValue() != 0 || output.length() <= 44) {
                        throw IOException("系统语音生成失败")
                    }
                    output.readBytes()
                }
            } finally {
                if (process.isAlive) process.destroyForcibly()
            }
        } finally {
            input.delete()
            output.delete()
            errorOutput.delete()
            dir.delete()
        }
    }

    private val windowsCommand: String = """
        ${'$'}ErrorActionPreference = 'Stop'
        Add-Type -AssemblyName System.Runtime.WindowsRuntime
        [Windows.Media.SpeechSynthesis.SpeechSynthesizer, Windows.Media.SpeechSynthesis, ContentType=WindowsRuntime] | Out-Null
        [Windows.Media.SpeechSynthesis.SpeechSynthesisStream, Windows.Media.SpeechSynthesis, ContentType=WindowsRuntime] | Out-Null
        ${'$'}voices = [Windows.Media.SpeechSynthesis.SpeechSynthesizer]::AllVoices
        ${'$'}synth = New-Object Windows.Media.SpeechSynthesis.SpeechSynthesizer
        try {
            if (${'$'}env:LINGUAREADER_SPEECH_VOICE) {
                ${'$'}voice = ${'$'}voices | Where-Object {
                    ${'$'}_.DisplayName -eq ${'$'}env:LINGUAREADER_SPEECH_VOICE -or ${'$'}_.Id -eq ${'$'}env:LINGUAREADER_SPEECH_VOICE
                } | Select-Object -First 1
                if (!${'$'}voice) { throw 'The requested system voice is not installed.' }
                ${'$'}synth.Voice = ${'$'}voice
            }
            ${'$'}method = [System.WindowsRuntimeSystemExtensions].GetMethods() | Where-Object {
                ${'$'}_.Name -eq 'AsTask' -and ${'$'}_.GetParameters().Count -eq 1 -and
                    ${'$'}_.GetParameters()[0].ParameterType.Name -eq 'IAsyncOperation`1'
            } | Select-Object -First 1
            ${'$'}text = [System.IO.File]::ReadAllText(${'$'}env:LINGUAREADER_SPEECH_INPUT)
            ${'$'}task = ${'$'}method.MakeGenericMethod([Windows.Media.SpeechSynthesis.SpeechSynthesisStream]).Invoke(
                ${'$'}null, @(${'$'}synth.SynthesizeTextToStreamAsync(${'$'}text)))
            ${'$'}stream = [System.IO.WindowsRuntimeStreamExtensions]::AsStreamForRead(${'$'}task.GetAwaiter().GetResult())
            try {
                ${'$'}target = [System.IO.File]::Create(${'$'}env:LINGUAREADER_SPEECH_OUTPUT)
                try { ${'$'}stream.CopyTo(${'$'}target) } finally { ${'$'}target.Dispose() }
            } finally { ${'$'}stream.Dispose() }
        } finally {
            ${'$'}synth.Dispose()
        }
    """.trimIndent().toByteArray(Charsets.UTF_16LE).let(Base64.getEncoder()::encodeToString)
}
