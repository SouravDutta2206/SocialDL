package com.socialdl.src.core.python

import com.chaquo.python.PyException
import com.chaquo.python.Python
import com.socialdl.src.core.common.di.PythonDispatcher
import com.socialdl.src.core.common.util.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Coroutine-safe bridge to the Chaquopy Python runtime.
 *
 * Guiding principles (§2.1 / §2.2 / §Phase 2):
 * 1. Lazily starts Chaquopy on a small dedicated [PythonDispatcher] pool. The GIL still
 *    serializes bytecode, but it is released on network I/O, so one slow or cancelled
 *    extraction no longer queues every later call behind it.
 * 2. Enforces a JSON-only boundary: scripts always return JSON strings; Kotlin parses them.
 * 3. Wraps calls in [runInterruptible] + timeout, converting tracebacks to [PythonExecutionException].
 */
@Singleton
open class PythonEngine @Inject constructor(
    @PythonDispatcher private val pythonDispatcher: CoroutineDispatcher
) {
    private val tag = "PythonEngine"

    /**
     * Suspending read/write gate shared between normal extractions (readers) and
     * live library hot-reloads (exclusive writers).
     *
     * Matches [com.socialdl.src.core.common.di.DispatchersModule]'s 2-thread pool:
     * - Readers acquire 1 permit (up to 2 concurrent extractions).
     * - Writers acquire [writerMutex] then all permits in FIFO order, draining any
     *   in-flight extraction and queueing new extractions until reload finishes.
     */
    private val writerMutex = Mutex()
    private val readerSemaphore = Semaphore(permits = MAX_CONCURRENT_READERS)

    /**
     * Executes a Python function and parses its JSON string return value.
     *
     * @param module The dot-separated Python module path (e.g. "common.ping", "yt_dlp_bridge.extract").
     * @param function The function name to call.
     * @param args Positional arguments to pass to the function.
     * @param timeoutMs Timeout in milliseconds (default 60 seconds).
     * @param redactArgs When true, arguments are omitted from the log line — use for
     *   credential-bearing calls (Instagram login). Never log secrets.
     * @param parse Function to parse the returned JSON string into type [T].
     */
    open suspend fun <T> run(
        module: String,
        function: String,
        vararg args: Any?,
        timeoutMs: Long = 60_000L,
        redactArgs: Boolean = false,
        parse: (String) -> T
    ): T = withContext(pythonDispatcher) {
        withTimeout(timeoutMs) {
            // Chaquopy starts on a background thread during app boot; every call
            // waits for it here instead of blocking Application.onCreate. The wait
            // lives inside this call's timeout so startup consumes the caller's
            // existing budget instead of adding a second full timeout on top.
            PythonBootstrap.awaitStarted(timeoutMs)
            readerSemaphore.withPermit {
                runInterruptible {
                    invokePython(module, function, args, redactArgs, parse)
                }
            }
        }
    }

    /**
     * Runs [block] exclusively with respect to all [run] invocations, draining
     * in-flight extractions before mutating `sys.path` / `sys.modules`.
     */
    open suspend fun <T> withExclusiveAccess(
        timeoutMs: Long = 60_000L,
        block: suspend () -> T,
    ): T = withTimeout(timeoutMs) {
        writerMutex.withLock {
            var acquired = 0
            try {
                while (acquired < MAX_CONCURRENT_READERS) {
                    readerSemaphore.acquire()
                    acquired++
                }
                block()
            } finally {
                repeat(acquired) { readerSemaphore.release() }
            }
        }
    }

    /** Executes a Python function while holding the exclusive hot-reload gate. */
    open suspend fun runExclusive(
        module: String,
        function: String,
        vararg args: Any?,
        timeoutMs: Long = 60_000L,
    ): String = withExclusiveAccess(timeoutMs) {
        withContext(pythonDispatcher) {
            PythonBootstrap.awaitStarted(timeoutMs)
            runInterruptible {
                invokePython(module, function, args, redactArgs = false) { it }
            }
        }
    }

    private fun <T> invokePython(
        module: String,
        function: String,
        args: Array<out Any?>,
        redactArgs: Boolean,
        parse: (String) -> T,
    ): T {
        return try {
            if (redactArgs) {
                Logger.d(tag, "Invoking $module.$function(<redacted>)")
            } else {
                Logger.d(tag, "Invoking $module.$function(${args.joinToString()})")
            }
            val py = Python.getInstance()
            val pyModule = py.getModule(module)
            val pyFunction = pyModule[function]
                ?: throw PythonExecutionException(
                    traceback = "Function '$function' not found in module '$module'",
                    message = "Function not found"
                )

            val result = if (args.isEmpty()) {
                pyFunction.call()
            } else {
                pyFunction.call(*args)
            }

            val jsonString = result?.toString() ?: ""
            Logger.d(tag, "$module.$function returned ${jsonString.length} chars")
            parse(jsonString)
        } catch (e: CancellationException) {
            throw e
        } catch (e: PyException) {
            val traceback = e.message ?: "Unknown Python error"
            Logger.e(tag, "Python error in $module.$function: $traceback", e)
            throw PythonExecutionException(
                traceback = traceback,
                message = "Python execution error in $module.$function",
                cause = e
            )
        } catch (e: Exception) {
            if (e is PythonExecutionException) throw e
            Logger.e(tag, "Unexpected error in $module.$function", e)
            throw PythonExecutionException(
                traceback = e.stackTraceToString(),
                message = e.message ?: "Unexpected error",
                cause = e
            )
        }
    }

    companion object {
        private const val MAX_CONCURRENT_READERS = 2
    }
}
