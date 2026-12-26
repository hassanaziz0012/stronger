package app.stronger.data

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Where updates and the changelog come from: this repo's GitHub releases, and nothing else.
 * Kept here (not in the updater) so the rules below can be unit tested.
 */
object ReleaseSource {
    const val OWNER = "hassanaziz0012"
    const val REPO = "stronger"
    /** The id the released APKs install as; other builds (e2e) can't be updated from here. */
    const val APP_ID = "app.stronger"
    const val API_URL = "https://api.github.com/repos/$OWNER/$REPO/releases?per_page=50"
    const val RELEASES_PAGE = "https://github.com/$OWNER/$REPO/releases"
    const val LANDING_PAGE = "https://stronger.hassandev.me"

    /** Every update APK must be downloaded from under this prefix (GitHub then redirects to its own file host). */
    const val DOWNLOAD_PREFIX = "https://github.com/$OWNER/$REPO/releases/download/"
}

/** A GitHub release as the REST API returns it (only the fields used here). */
@Serializable
data class GitHubRelease(
    @SerialName("tag_name") val tag: String,
    val name: String? = null,
    val body: String? = null,
    val draft: Boolean = false,
    val prerelease: Boolean = false,
    @SerialName("published_at") val publishedAt: String? = null,
    val assets: List<GitHubAsset> = emptyList(),
)

@Serializable
data class GitHubAsset(
    val name: String,
    @SerialName("browser_download_url") val url: String,
    val size: Long = 0,
)

/** A plain major.minor.patch version; anything after the numbers ("-beta") is ignored. */
data class AppVersion(val parts: List<Int>) : Comparable<AppVersion> {
    override fun compareTo(other: AppVersion): Int {
        for (i in 0 until maxOf(parts.size, other.parts.size)) {
            val d = parts.getOrElse(i) { 0 }.compareTo(other.parts.getOrElse(i) { 0 })
            if (d != 0) return d
        }
        return 0
    }

    override fun toString() = parts.joinToString(".")

    companion object {
        /** "v1.2.3", "1.2.3" or "Stronger 1.2.3" → 1.2.3; null when there's no number at the start. */
        fun parse(text: String?): AppVersion? {
            val m = Regex("""(\d+(?:\.\d+)*)""").find(text?.trim()?.removePrefix("v")?.removePrefix("V") ?: return null) ?: return null
            return AppVersion(m.value.split('.').map { it.toIntOrNull() ?: return null })
        }
    }
}

/** One version's entry in the in-app changelog. */
data class ChangelogEntry(val version: String, val date: LocalDate?, val notes: String)

/** The newest published release with an APK we'd install, if it's newer than [current]. */
fun newerRelease(releases: List<GitHubRelease>, current: String): GitHubRelease? {
    val now = AppVersion.parse(current) ?: return null
    return releases
        .filter { !it.draft && !it.prerelease && updateApk(it) != null }
        .mapNotNull { r -> AppVersion.parse(r.tag)?.let { it to r } }
        .filter { it.first > now }
        .maxByOrNull { it.first }
        ?.second
}

/** The changelog of every version after [current] up to [newest], newest first, for the update prompt. */
fun changesSince(releases: List<GitHubRelease>, current: String, newest: GitHubRelease): List<ChangelogEntry> {
    val from = AppVersion.parse(current) ?: return emptyList()
    val to = AppVersion.parse(newest.tag) ?: return emptyList()
    return changelog(releases.filter { r -> !r.prerelease && AppVersion.parse(r.tag)?.let { it > from && it <= to } == true })
}

/** The release's APK, only when it's served from this repo's releases over https. */
fun updateApk(release: GitHubRelease): GitHubAsset? = release.assets.firstOrNull { a ->
    a.name.endsWith(".apk", ignoreCase = true) &&
        a.url.startsWith(ReleaseSource.DOWNLOAD_PREFIX) &&
        // Exactly "<tag>/<file>.apk" after the prefix: no "..", extra slashes or a second host.
        releaseFilePath.matches(a.url.substring(ReleaseSource.DOWNLOAD_PREFIX.length))
}

private val releaseFilePath = Regex("""v?\d[\w.-]*/[\w-]+(\.[\w-]+)*\.apk""")

/** Published releases, newest first, as changelog entries. Not prereleases: "1.2.0-beta" would show up as another 1.2.0. */
fun changelog(releases: List<GitHubRelease>): List<ChangelogEntry> = releases
    .filter { !it.draft && !it.prerelease }
    .mapNotNull { r -> AppVersion.parse(r.tag)?.let { it to r } }
    .distinctBy { it.first }
    .sortedByDescending { it.first }
    .map { (v, r) ->
        ChangelogEntry(
            version = v.toString(),
            date = r.publishedAt?.let { runCatching { Instant.parse(it).atZone(ZoneId.systemDefault()).toLocalDate() }.getOrNull() },
            notes = releaseNotes(r.body),
        )
    }

/**
 * The "what changed" part of a release body: drops the install instructions that release.sh adds
 * (everything from the changelog-end marker, or from the paragraph starting "Install `"), turns
 * markdown bullets into •, and strips trailing PR references like " (#3)".
 */
fun releaseNotes(body: String?): String {
    val text = body.orEmpty().replace("\r\n", "\n")
    val cut = listOf(text.indexOf(CHANGELOG_END), Regex("""(?m)^Install `""").find(text)?.range?.first ?: -1)
        .filter { it >= 0 }.minOrNull() ?: text.length
    return text.substring(0, cut).lines()
        .filterNot { it.trimStart().startsWith("Features are listed in the README") }
        .joinToString("\n") { line ->
            Regex("""^\s*[-*]\s+""").replace(line, "• ").replace(Regex("""\s*\(#\d+\)\s*$"""), "")
        }
        .trim()
        .ifEmpty { "No notes for this version." }
}

/** release.sh puts this between a release's changelog and its install instructions. */
const val CHANGELOG_END = "<!-- changelog-end -->"
