package com.grimengine.app.access

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.concurrent.TimeUnit

enum class RootAccessStatus { NOT_CHECKED, AVAILABLE, DENIED, UNAVAILABLE, TIMEOUT, ERROR }

data class RootAccessState(
    val status: RootAccessStatus = RootAccessStatus.NOT_CHECKED,
    val detail: String = "Root не проверен"
)

/**
 * Explicit, read-only Root probe. The only command is the fixed identity query
 * "id"; callers must invoke it from a user action, never during app startup.
 */
class RootAccessController {
    suspend fun checkExplicitly(): RootAccessState = withContext(Dispatchers.IO) {
        var process: Process? = null
        try {
            process = ProcessBuilder("su", "-c", "id")
                .redirectErrorStream(true)
                .start()

            if (!process.waitFor(8, TimeUnit.SECONDS)) {
                process.destroyForcibly()
                return@withContext RootAccessState(
                    RootAccessStatus.TIMEOUT,
                    "Проверка Root превысила 8 секунд"
                )
            }

            val output = process.inputStream.bufferedReader().use { it.readText() }.trim()
            val isRootUid = Regex("""(?:^|\s)uid=0(?:\(|\s|$)""").containsMatchIn(output)
            if (process.exitValue() == 0 && isRootUid) {
                RootAccessState(RootAccessStatus.AVAILABLE, "Подтверждён UID 0")
            } else {
                RootAccessState(
                    RootAccessStatus.DENIED,
                    if (output.isBlank()) "Root-доступ отклонён или недоступен" else output.take(120)
                )
            }
        } catch (_: IOException) {
            RootAccessState(RootAccessStatus.UNAVAILABLE, "su не найден или недоступен")
        } catch (e: SecurityException) {
            RootAccessState(RootAccessStatus.DENIED, "Запуск проверки Root запрещён")
        } catch (_: Exception) {
            RootAccessState(RootAccessStatus.ERROR, "Не удалось проверить Root")
        } finally {
            runCatching { process?.destroy() }
        }
    }
}
