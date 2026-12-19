package com.connor.devqueuemanager.data

import org.json.JSONObject

/**
 * Settings import: a settings bundle is a small JSON file with this
 * app's server values, so first setup is one file open and one
 * approval tap instead of typing each value by hand. The file lives
 * in the synced settings folder and carries only the values the
 * settings form itself stores.
 *
 * Format (generic across apps, version 1):
 *
 *     {
 *       "appId": "com.connor.devqueuemanager",
 *       "formatVersion": 1,
 *       "fields": { "Queue server URL": "https://…", … }
 *     }
 *
 * Field keys are the settings-form field names, the same names the
 * app's Bitwarden item uses. A bundle for another app is rejected
 * outright: importing the wrong app's file would silently write
 * nonsense into the connection settings.
 */
data class ImportBundle(
    val appId: String,
    val formatVersion: Int,
    val fields: Map<String, String>,
)

/** The file exists but is not a readable settings bundle. */
class InvalidBundleException(message: String) : Exception(message)

/** The bundle parses but belongs to a different app. */
class WrongAppException(val bundleAppId: String) : Exception(
    "This settings file is for $bundleAppId, not for this app."
)

object SettingsImport {

    const val FORMAT_VERSION = 1
    const val APP_ID = "com.connor.devqueuemanager"

    /** The settings-form fields this app consumes, grouped by the
     *  service each one belongs to. The import summary and the
     *  post-import probes are driven from this. */
    val FIELD_SECTIONS: Map<String, String> = mapOf(
        "Queue server URL" to "Queue",
        "Viewer key (x-api-key)" to "Queue",
        "Z.ai API key" to "Quota (Z.ai)",
        "Quota endpoint URL" to "Quota (Z.ai)",
    )

    /** Parses and validates bundle text. Throws [WrongAppException]
     *  for another app's bundle, [InvalidBundleException] for
     *  anything that is not a version-1 bundle at all. */
    fun parse(text: String): ImportBundle {
        val root = try {
            JSONObject(text)
        } catch (e: Exception) {
            throw InvalidBundleException("Not a settings file: $e")
        }
        val appId = root.optString("appId", "")
        if (appId.isEmpty()) {
            throw InvalidBundleException("The settings file has no appId.")
        }
        if (appId != APP_ID) throw WrongAppException(appId)
        val version = root.optInt("formatVersion", -1)
        if (version != FORMAT_VERSION) {
            throw InvalidBundleException(
                "Unsupported settings format version: $version"
            )
        }
        val fieldsJson = root.optJSONObject("fields")
            ?: throw InvalidBundleException("The settings file has no fields object.")
        val fields = LinkedHashMap<String, String>()
        for (key in fieldsJson.keys()) {
            when (val value = fieldsJson.get(key)) {
                is String -> fields[key] = value
                is Boolean -> fields[key] = value.toString()
                is Int -> fields[key] = value.toString()
                is Long -> fields[key] = value.toString()
                is Double -> fields[key] = value.toString()
                else -> throw InvalidBundleException(
                    "Field \"$key\" is not a simple value."
                )
            }
        }
        return ImportBundle(appId, version, fields)
    }

    /** Writes the bundle's known fields through the same store save
     *  the settings form uses, and returns the applied field names.
     *  Unknown fields are skipped. Secrets never pass through any
     *  visible state: the section UI shows field names only. */
    fun apply(bundle: ImportBundle, store: SettingsStore): List<String> {
        val applied = mutableListOf<String>()
        val current = store.current()
        var s = current
        for ((name, value) in bundle.fields) {
            when (name) {
                "Queue server URL" -> s = s.copy(queueBaseUrl = value.trim())
                "Viewer key (x-api-key)" -> s = s.copy(queueApiKey = value)
                "Z.ai API key" -> s = s.copy(zaiApiKey = value)
                "Quota endpoint URL" -> s = s.copy(zaiQuotaUrl = value.trim())
                else -> continue
            }
            applied.add(name)
        }
        if (applied.isNotEmpty()) store.save(s)
        return applied
    }
}

/** One post-import probe outcome, shown verbatim: the same line the
 *  settings form's Test connection produces for that service. */
data class ImportSectionResult(
    val section: String,
    val ok: Boolean,
    val detail: String,
)
