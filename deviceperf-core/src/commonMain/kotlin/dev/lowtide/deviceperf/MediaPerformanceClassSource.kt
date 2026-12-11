package dev.lowtide.deviceperf

/**
 * Reads the platform's media performance class: the yearly performance floor Android defines
 * (`Build.VERSION.MEDIA_PERFORMANCE_CLASS`), or `null` where the platform has no such thing.
 *
 * The read is `suspend` because the value may come from a slow place: a Play services call, or a
 * file the platform writes on first use. The library runs it once per process in the background
 * and keeps waiting for it after its caller stops, so the source should be cancellable and must
 * not block a thread for long.
 *
 * A positive answer is cached for the current OS build and the source is not asked again until the
 * OS changes. A non-positive answer means "this device has no media performance class" and is
 * cached as `0`, which is used at once but still asked again in the background, once per launch,
 * the first time `profile()` is called: that answer can change without an OS update. `null` means
 * "I could not tell", which is not cached.
 */
public fun interface MediaPerformanceClassSource {
    public suspend fun mediaPerformanceClass(): Int?
}
