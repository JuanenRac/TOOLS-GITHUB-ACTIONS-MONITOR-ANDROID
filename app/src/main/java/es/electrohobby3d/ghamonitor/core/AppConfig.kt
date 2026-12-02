// TOOLS-GITHUB-ACTIONS-MONITOR-ANDROID - the tuned values of the app, read from assets/app_config.json (nothing tuned lives in the code).
// Copyright (C) 2026 JuanenRac (Electro Hobby 3D). GPL-3.0-or-later.
package es.electrohobby3d.ghamonitor.core

import org.json.JSONException
import org.json.JSONObject

/** The file is damaged or lacks something the app cannot work without. */
class ConfigException(message: String) : Exception(message)

data class ApiConfig(val connectTimeoutMs: Int, val readTimeoutMs: Int, val maxResponseBytes: Int)

data class PushConfig(
    val enabledByDefault: Boolean,
    val onlyLevel: Level,
    val maxTitleChars: Int,
    val rememberAlertIds: Int,
    val channelId: String,
)

/** The lessons tab is off until the person turns it on in the settings; [maxShown] caps how many lessons one list shows. */
data class LessonsConfig(val enabledByDefault: Boolean, val maxShown: Int)

data class DeepLinkConfig(val scheme: String, val host: String)

/**
 * The remote connections (a private network, a tunnel or an open port). They are off until the person turns them on; [homeProbeConnectMs] is how long the home address
 * gets before the next route is tried; [attempts] and [backoffMs] are how a read is repeated when the network drops; [skipAfterFailureMs] is how long a route that failed is left alone.
 */
data class RemoteConfig(
    val enabledByDefault: Boolean,
    val maxProfiles: Int,
    val connectTimeoutMs: Int,
    val readTimeoutMs: Int,
    val homeProbeConnectMs: Int,
    val attempts: Int,
    val backoffMs: Int,
    val skipAfterFailureMs: Int,
    val relayEnabledByDefault: Boolean,
)

data class AppConfig(
    val api: ApiConfig,
    val endpoints: Map<String, String>,
    val push: PushConfig,
    val lessons: LessonsConfig,
    val deepLink: DeepLinkConfig,
    val remote: RemoteConfig,
) {
    /** The path of an endpoint of the monitor. */
    fun path(name: String): String = endpoints[name] ?: throw ConfigException("no endpoint named $name")

    companion object {
        /** Names every endpoint the app calls: a file without one is refused when it is read, not when the screen opens. */
        val REQUIRED_ENDPOINTS = listOf("auth_me", "login", "logout", "health", "accounts", "alerts", "team_health", "proposals", "lessons")
        private val SEGMENT = Regex("^[A-Za-z0-9_.-]{1,100}\$")
        private val PATH = Regex("^/api/[A-Za-z0-9_/-]{1,150}\$")

        fun parse(text: String): AppConfig {
            try {
                val root = JSONObject(text)
                val api = root.getJSONObject("api")
                val endpoints = root.getJSONObject("endpoints")
                val push = root.getJSONObject("push")
                val lessons = root.getJSONObject("lessons")
                val link = root.getJSONObject("deep_link")
                val remote = root.getJSONObject("remote")
                val map = LinkedHashMap<String, String>()
                for (name in REQUIRED_ENDPOINTS) {
                    val value = endpoints.getString(name)
                    if (!PATH.matches(value)) throw ConfigException("endpoint $name is not a path of the API of the monitor")
                    map[name] = value
                }
                val level = Level.parse(push.getString("only_level")) ?: throw ConfigException("push.only_level is not a level")
                return AppConfig(
                    api = ApiConfig(
                        connectTimeoutMs = ranged(api.getInt("connect_timeout_ms"), 500, 120_000, "connect_timeout_ms"),
                        readTimeoutMs = ranged(api.getInt("read_timeout_ms"), 500, 300_000, "read_timeout_ms"),
                        maxResponseBytes = ranged(api.getInt("max_response_bytes"), 10_000, 50_000_000, "max_response_bytes"),
                    ),
                    endpoints = map,
                    push = PushConfig(
                        enabledByDefault = push.getBoolean("enabled_by_default"),
                        onlyLevel = level,
                        maxTitleChars = ranged(push.getInt("max_title_chars"), 10, 300, "max_title_chars"),
                        rememberAlertIds = ranged(push.getInt("remember_alert_ids"), 10, 5000, "remember_alert_ids"),
                        channelId = push.getString("channel_id").also { if (!SEGMENT.matches(it)) throw ConfigException("bad channel id") },
                    ),
                    lessons = LessonsConfig(lessons.getBoolean("enabled_by_default"), ranged(lessons.getInt("max_shown"), 1, 500, "max_shown")),
                    deepLink = DeepLinkConfig(link.getString("scheme"), link.getString("host")),
                    remote = RemoteConfig(
                        enabledByDefault = remote.getBoolean("enabled_by_default"),
                        maxProfiles = ranged(remote.getInt("max_profiles"), 1, 20, "max_profiles"),
                        connectTimeoutMs = ranged(remote.getInt("connect_timeout_ms"), 500, 120_000, "remote.connect_timeout_ms"),
                        readTimeoutMs = ranged(remote.getInt("read_timeout_ms"), 500, 300_000, "remote.read_timeout_ms"),
                        homeProbeConnectMs = ranged(remote.getInt("home_probe_connect_ms"), 200, 30_000, "home_probe_connect_ms"),
                        attempts = ranged(remote.getInt("attempts"), 1, 5, "attempts"),
                        backoffMs = ranged(remote.getInt("backoff_ms"), 0, 10_000, "backoff_ms"),
                        skipAfterFailureMs = ranged(remote.getInt("skip_after_failure_ms"), 0, 600_000, "skip_after_failure_ms"),
                        relayEnabledByDefault = remote.getBoolean("relay_enabled_by_default"),
                    ),
                )
            } catch (e: JSONException) {
                throw ConfigException("app_config.json: " + (e.message ?: "unreadable"))
            }
        }

        private fun ranged(value: Int, low: Int, high: Int, name: String): Int {
            if (value !in low..high) throw ConfigException("$name must be between $low and $high")
            return value
        }
    }
}
