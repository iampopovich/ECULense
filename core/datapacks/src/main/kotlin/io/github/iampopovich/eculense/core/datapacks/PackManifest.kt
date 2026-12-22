package io.github.iampopovich.eculense.core.datapacks

/** Pack file. sha256/size are known only for the pinned version; for an update they are null (response length is checked). */
data class PackFile(
    val name: String,
    val url: String,
    val sizeBytes: Long? = null,
    val sha256: String? = null,
)

/** Where to find the latest pack version for the weekly update check. */
sealed interface UpdateSource {
    /** No check: the version changes only with an app release. */
    data object None : UpdateSource

    /**
     * GitHub releases: tag from the `https://github.com/<repo>/releases/latest` redirect (no REST API, it is rate-limited per IP).
     * files: file name → URL template with `{tag}` (release asset, or raw file at the tag if there are no assets).
     */
    data class GithubRelease(val repo: String, val files: Map<String, String>) : UpdateSource {
        fun fileUrl(tag: String, name: String) = files.getValue(name).replace("{tag}", tag)
    }

    /** Version is a JSON string field (OBDex: `meta.json` → `generated_at`); file URLs don't change. */
    data class JsonField(val url: String, val field: String) : UpdateSource
}

/**
 * Data pack description: what, from where, which version, under which license. Versions are pinned in code ([PackCatalog]);
 * update = new tag/source version, the file is taken unchanged (for ODbL, no derived database).
 */
data class PackManifest(
    val id: String,
    val title: String,
    val description: String,
    val version: String,
    val files: List<PackFile>,
    val license: String,
    val licenseUrl: String,
    val sourceUrl: String,
    /** Attribution line for «About» (English, as the sources publish it). */
    val attribution: String,
    val update: UpdateSource = UpdateSource.None,
    /**
     * Localized title/description/license of the built-in reference packs (0 — none: [title], [description] and [license] are shown as is). The plain fields stay English for logs and tests.
     */
    val titleRes: Int = 0,
    val descriptionRes: Int = 0,
    val licenseRes: Int = 0,
) {
    val sizeBytes: Long? get() = files.map { it.sizeBytes ?: return null }.sum()

    /** Files of a different version: for GitHub releases the URL depends on the tag, the new version's hash is unknown. */
    fun filesFor(version: String): List<PackFile> = when {
        version == this.version -> files
        update is UpdateSource.GithubRelease -> update.files.keys.map { PackFile(it, update.fileUrl(version, it)) }
        else -> files.map { it.copy(sizeBytes = null, sha256 = null) }
    }
}

/** Version directory name: tags and ISO dates contain «:», which is better kept out of paths. */
internal fun versionDir(version: String): String = version.replace(Regex("[^A-Za-z0-9._-]"), "_")
