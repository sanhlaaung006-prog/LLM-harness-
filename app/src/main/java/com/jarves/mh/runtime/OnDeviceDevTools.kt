package com.jarves.mh.runtime

import android.content.Context
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * On-device dev tools in the REA spirit: bounded, approval-classed commands
 * that run inside the Ubuntu runtime and return capped, structured output
 * instead of letting the agent improvise shell pipelines.
 *
 * This is the native half of `dsh-plugins/android-dev`: the Kotlin service
 * executes the tool, the dsh plugin exposes it to the agent. Every command
 * carries a wall-clock budget, output is truncated to [maxOutputBytes], and
 * write-class actions are approval-gated by android-policy.
 *
 * Mirrors [OnDeviceRea]'s process handling (PRoot spawn, bounded output,
 * forced kill on deadline) so both tools behave identically on constrained
 * devices.
 */
internal class OnDeviceDevTools(private val context: Context) {

    private val installer = RuntimeInstaller(context)

    enum class ApprovalClass { READ, WRITE }

    data class ToolResult(
        val tool: String,
        val exitCode: Int,
        val output: String,
        val truncated: Boolean,
        val durationMs: Long,
    ) {
        val ok: Boolean get() = exitCode == 0
    }

    private data class Spec(
        val tool: String,
        val approval: ApprovalClass,
        val timeoutMs: Long,
        val shell: String,
    )

    /** Read-class tools are approval-free; write-class goes through android-policy. */
    fun describe(tool: String): Pair<ApprovalClass, Long>? {
        val spec = specs[tool] ?: return null
        return spec.approval to spec.timeoutMs
    }

    private val specs: Map<String, Spec> = listOf(
        Spec("dev_build", ApprovalClass.READ, 600_000, "./gradlew assembleDebug --console=plain -q"),
        Spec("dev_test", ApprovalClass.READ, 600_000, "./gradlew testDebugUnitTest --console=plain"),
        Spec("dev_lint", ApprovalClass.READ, 300_000, "./gradlew ktlintCheck detekt --console=plain"),
        Spec("dev_git", ApprovalClass.READ, 60_000, "git status --short --branch && git log --oneline -10"),
        Spec("dev_search", ApprovalClass.READ, 60_000, "grep -rn --include=*.kt --include=*.ts -F %q ."),
        Spec("dev_tree", ApprovalClass.READ, 30_000, "find . -maxdepth 3 -not -path '*/.git/*' -not -path '*/build/*' | head -200"),
        Spec("dev_format", ApprovalClass.WRITE, 300_000, "./gradlew ktfmtFormat --console=plain"),
        Spec("dev_run", ApprovalClass.WRITE, 120_000, ""),
        Spec("dev_deps", ApprovalClass.READ, 300_000, "./gradlew dependencies --configuration releaseRuntimeClasspath --console=plain"),
        Spec("dev_apk", ApprovalClass.READ, 900_000, "./gradlew assembleDebug --console=plain && ls -la app/build/outputs/apk/debug/"),
        Spec("dev_logs", ApprovalClass.READ, 30_000, "tail -n 200 ~/app.log"),
        Spec("dev_server", ApprovalClass.WRITE, 60_000, ""),
        Spec("dev_profile", ApprovalClass.READ, 60_000, "df -h /du && du -sh . 2>/dev/null && ls -la app/build/outputs/apk/debug/ 2>/dev/null || true"),
    ).associateBy(Spec::tool)

    suspend fun run(
        tool: String,
        argument: String?,
        projectId: String,
        extraTimeoutMs: Long? = null,
    ): ToolResult = withContext(Dispatchers.IO) {
        val spec = specs[tool] ?: error("Unknown dev tool: $tool")
        val runtime = installer.installedRuntime()
        val workspace = File(context.filesDir, "workspaces/$projectId").apply { mkdirs() }
        val log = File(context.cacheDir, "dev-${tool}-${System.nanoTime()}.log")
        val command = commandFor(spec, argument)
        val deadline = extraTimeoutMs?.coerceAtMost(spec.timeoutMs * 2) ?: spec.timeoutMs
        val startedAt = System.currentTimeMillis()
        val process = installer.process(
            proot = runtime.proot,
            rootfs = runtime.rootfs,
            workspace = workspace,
            environment = buildMap {
                put("HOME", "/root")
                put("NO_COLOR", "1")
                put("CI", "1")
            },
            guestCommand = listOf("/bin/sh", "-c", command),
            outputFile = log,
            ptyRows = 40,
            ptyColumns = 120,
        )
        try {
            process.outputStream.close()
            val exit = withTimeoutOrNull(deadline) {
                while (process.isAlive) {
                    if (log.length() > maxOutputBytes * 4) {
                        process.destroyForcibly()
                        break
                    }
                    delay(120)
                }
                process.waitFor()
            }
            val finished = System.currentTimeMillis() - startedAt
            val exitCode = exit ?: -1
            val text = if (log.isFile) log.readText().takeLast(maxOutputBytes) else ""
            val output = if (exit == null) {
                "[timed out after ${deadline / 1000}s]\n$text"
            } else {
                text
            }
            ToolResult(
                tool = tool,
                exitCode = exitCode,
                output = output,
                truncated = log.length() > maxOutputBytes,
                durationMs = finished,
            )
        } finally {
            if (process.isAlive) {
                process.destroyForcibly()
                process.waitFor()
            }
            log.delete()
        }
    }

    private fun commandFor(spec: Spec, argument: String?): String {
        val arg = argument.orEmpty()
        return when (spec.tool) {
            "dev_search" -> {
                require(arg.isNotBlank()) { "dev_search needs a query." }
                val safe = arg.replace("'", "'\\''")
                "grep -rn -F --include=*.kt --include=*.ts --include=*.tsx --include=*.java " +
                    "--include=*.xml --include=*.gradle.kts '$safe' . | head -200"
            }
            "dev_run" -> {
                require(arg.isNotBlank()) { "dev_run needs a command." }
                require(!arg.contains('\u0000')) { "Invalid command." }
                "exec timeout 120 sh -c ${shellQuote(arg)}"
            }
            "dev_git" -> when (arg.ifBlank { "status" }) {
                "status" -> specs.getValue("dev_git").shell
                "diff" -> "git diff --stat && git diff | head -400"
                "log" -> "git log --oneline -20"
                "branches" -> "git branch -vv"
                else -> "git status --short --branch"
            }
            "dev_server" -> {
                // Start/stop is intentionally explicit; stopping by port is safest.
                when {
                    arg.startsWith("stop") -> {
                        val port = arg.substringAfter("stop").trim().toIntOrNull() ?: 8080
                        "pkill -f ':$port' || true; echo stopped"
                    }
                    else -> {
                        val script = arg.ifBlank { "python3 -m http.server 8080" }
                        "nohup $script > /tmp/dev-server.log 2>&1 & echo started"
                    }
                }
            }
            else -> spec.shell
        }
    }

    private fun shellQuote(value: String): String = "'" + value.replace("'", "'\\''") + "'"

    private companion object {
        private const val maxOutputBytes = 32 * 1024
    }
}
