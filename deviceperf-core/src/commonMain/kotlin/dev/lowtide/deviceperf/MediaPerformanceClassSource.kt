package dev.lowtide.deviceperf

/**
 * Reads the platform's media performance class: the yearly performance floor Android defines
 * (`Build.VERSION.MEDIA_PERFORMANCE_CLASS`), or `null` where the platform has no such thing.
 *
 * The read is `suspend` because the value may come from a slow place: a Play services call, or a
 * file the platform writes on first use. Callers must be able to abandon it, so the source should
 * be cancellable and must not block a thread for long.
 *
 * A non-positive answer means "this device has no media performance class", which is also cached;
 * `null` means "I could not tell", which is not.
 */
public fun interface MediaPerformanceClassSource {
    public suspend fun mediaPerformanceClass(): Int?
}
