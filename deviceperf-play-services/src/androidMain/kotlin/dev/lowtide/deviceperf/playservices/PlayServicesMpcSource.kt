package dev.lowtide.deviceperf.playservices

import android.content.Context
import com.google.android.gms.deviceperformance.DevicePerformance as GmsDevicePerformance
import dev.lowtide.deviceperf.MediaPerformanceClassSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.tasks.await

/**
 * Reads the media performance class from Google Play services.
 *
 * Play services answers the class with a `Task`, so the read is `suspend` and returns whenever the
 * task does; `await` resumes on the caller's dispatcher. Use this when the app ships Play services
 * and wants the class on a device whose own `Build.VERSION.MEDIA_PERFORMANCE_CLASS` is too old to
 * report it: the classifier keeps the higher of the two, so this source only has to report what it
 * knows and the engine merges it with the build's own answer.
 *
 * It answers `null` when the class is unknown *and* when Play services is missing, too old or
 * failing. This source is optional and never a reason to fail a classification: a device without
 * Play services still has RAM, CPU and hardware signals, so "could not tell" is the right answer
 * for the one signal this source owns.
 *
 * @param context any context of the app; only its application context is kept, because the source
 *   may live as long as the classifier that holds it.
 */
public class PlayServicesMpcSource(context: Context) : MediaPerformanceClassSource {

    private val appContext: Context = context.applicationContext ?: context

    override suspend fun mediaPerformanceClass(): Int? =
        try {
            GmsDevicePerformance.getClient(appContext).mediaPerformanceClass().await()
        } catch (cancellation: CancellationException) {
            // A cancelled GMS task also throws CancellationException, so this cannot simply be
            // rethrown: ensureActive rethrows only when the caller's own job is gone, which is the
            // one case where swallowing the exception would hide a real cancellation.
            currentCoroutineContext().ensureActive()
            null
        } catch (throwable: Throwable) {
            // Throwable, not Exception: a device with no Play services, or one with a Play
            // services too old to hold this class, throws Errors such as NoClassDefFoundError out
            // of the client lookup, and the library's engine only catches Exception.
            null
        }
}
