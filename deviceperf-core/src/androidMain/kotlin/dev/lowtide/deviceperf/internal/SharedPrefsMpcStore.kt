package dev.lowtide.deviceperf.internal

import android.content.Context
import android.content.SharedPreferences

/** The prefs file this library owns; named after the package so nothing else collides. */
private const val PREFS_NAME = "dev.lowtide.deviceperf"

/** Prefix of every media performance class entry, followed by the OS build key. */
private const val MPC_KEY_PREFIX = "mpc:"

/**
 * Keeps the media performance class in this app's [SharedPreferences], one entry per OS build.
 *
 * Only the entry of the build the value was read on is kept: the class belongs to the OS build,
 * and after an update the old entry is stale, so writing drops every other build's entry instead
 * of growing the file launch after launch.
 *
 * The file is opened on first use rather than in the constructor, so creating a
 * [dev.lowtide.deviceperf.DeviceClassifier] does no disk I/O on the caller's thread. [context] is
 * expected to be an application context: the store lives as long as its classifier.
 */
internal class SharedPrefsMpcStore(private val context: Context) : MpcStore {

    private val preferences: SharedPreferences by lazy {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    override fun get(buildKey: String): Int? {
        val key = mpcKey(buildKey)
        // `contains` rather than a default value: a stored 0 means "this device has no class",
        // which is an answer, and must not be confused with "nothing is stored".
        return if (preferences.contains(key)) preferences.getInt(key, 0) else null
    }

    override fun put(buildKey: String, mpc: Int) {
        val key = mpcKey(buildKey)
        val editor = preferences.edit()
        for (stored in preferences.all.keys) {
            if (stored.startsWith(MPC_KEY_PREFIX)) editor.remove(stored)
        }
        editor.putInt(key, mpc)
        // apply(), not commit(): the next launch is the earliest reader, so there is nothing to
        // wait for here.
        editor.apply()
    }

    private fun mpcKey(buildKey: String): String = MPC_KEY_PREFIX + buildKey
}
