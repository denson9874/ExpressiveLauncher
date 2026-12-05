package app.lawnchair.ui.preferences.about

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import com.android.launcher3.R
import java.io.File

/**
 * Represents the UI state for the "About" screen.
 *
 * This data class holds all the information displayed on the "About" screen,
 * including application version details, team member lists, relevant links,
 * and the current state of the update checker.
 *
 * @param versionName The current version name of the application.
 * @param commitHash The commit hash of the current build.
 * @param coreTeam A list of [TeamMember] objects representing the core development team.
 * @param supportAndPr A list of [TeamMember] objects representing support and public relations.
 * @param topLinks A list of [Link] objects representing useful external links (e.g., social media, website).
 * @param bottomLinks A list of [Link] objects representing community destinations.
 * @param updateState The current [UpdateState] of the application's update checker.
 */
data class AboutUiState(
    val versionName: String = "",
    val commitHash: String = "",
    val coreTeam: List<TeamMember> = emptyList(),
    val supportAndPr: List<TeamMember> = emptyList(),
    val topLinks: List<Link> = emptyList(),
    val bottomLinks: List<Link> = emptyList(),
    val updateState: UpdateState = UpdateState.Hidden,
    val selectedUpdateChannel: String? = null,
)

/**
 * Represents a team member involved in the project.
 *
 * This data class stores information about a team member, including their name,
 * role, profile photo, social link, GitHub username, and contribution status.
 *
 * @param name The name of the team member.
 * @param role The [Role] of the team member within the project.
 * @param photoUrl The remote profile photo used by inherited Lawnchair product variants.
 * @param photoResId The optional bundled profile photo used by Expressive Launcher.
 * @param socialUrl The URL to the team member's primary profile or website.
 * @param githubUsername The team member's GitHub username, when activity is tracked.
 * @param status The current contribution status.
 */
data class TeamMember(
    val name: String,
    val role: Role,
    val photoUrl: String? = null,
    @DrawableRes val photoResId: Int? = null,
    val socialUrl: String,
    val githubUsername: String? = null,
    val status: ContributorStatus = ContributorStatus.Idle,
)

/**
 * Represents the role of a team member within the project.
 *
 * This enum class defines the different roles a contributor can have,
 * each associated with a string resource ID for its description.
 *
 * @param descriptionResId The resource ID of the string describing the role.
 */
enum class Role(val descriptionResId: Int) {
    Development(descriptionResId = R.string.development),
    DevOps(descriptionResId = R.string.devops),
    QuickSwitchMaintenance(descriptionResId = R.string.quickswitch_maintenance),
    Support(descriptionResId = R.string.support),
    SupportAndPr(descriptionResId = R.string.support_and_pr),
    DesignAndDevelopment(descriptionResId = R.string.design_and_development),
}

/**
 * Represents a social or community link.
 *
 * This data class is used to store information about external links,
 * such as links to social media profiles or community forums.
 *
 * @param iconResId The resource ID of the drawable to be used as the icon for the link.
 * @param labelResId The resource ID of the string to be used as the label for the link.
 * @param url The URL string that the link points to.
 */
data class Link(
    @DrawableRes val iconResId: Int,
    @StringRes val labelResId: Int,
    val url: String,
)

/**
 * Sealed interface representing the state of the update checker.
 *
 * This interface defines the different states the update checker can be in,
 * from hidden to downloaded, including intermediate states like checking and downloading.
 */
sealed interface UpdateState {
    /** The update checker is hidden, typically because it's not a nightly build or update checking is disabled. */
    data object Hidden : UpdateState

    /** The update checker is currently checking for updates. */
    data object Checking : UpdateState

    /** The application is up to date, no new updates available. */
    data object UpToDate : UpdateState

    /** Selected channel is behind this installation; wait without downgrading. */
    data class WaitingForChannel(val versionName: String, val channelName: String) : UpdateState

    /**
     * A new update is available. Contains the name and URL of the update.
     * @param name The name of the available update (used in `Available` state).
     * @param url The URL to download the update from (used in `Available` state).
     * @param expectedSha256 The expected SHA256 hash of the APK for verification (optional).
     */
    data class Available(
        val name: String,
        val url: String,
        val changelogState: ChangelogState?,
        val expectedSha256: String? = null,
        val expectedSizeBytes: Long? = null,
        val expectedVersionCode: Long? = null,
        val expectedPackageName: String? = null,
        val releaseNotes: String? = null,
    ) : UpdateState

    /**
     * An update is currently being downloaded. Contains the download progress.
     * @param progress The progress of the download, as a float between 0.0 and 1.0 (used in `Downloading` state).
     */
    data class Downloading(val progress: Float) : UpdateState

    /**
     * An update has been successfully downloaded. Contains the downloaded file.
     * @param file The [File] object representing the downloaded update package (used in `Downloaded` state).
     */
    data class Downloaded(val file: File) : UpdateState

    /** An update check, download, verification, or install handoff failed. */
    data class Failed(
        val reason: UpdateFailureReason = UpdateFailureReason.CHECK_FAILED,
    ) : UpdateState

    /** An major update has detected. */
    data class MajorUpdate(val file: File) : UpdateState

    /** An major update has detected. */
    data class Disabled(val reason: UpdateDisabledReason) : UpdateState
}

enum class UpdateFailureReason {
    CHECK_FAILED,
    DOWNLOAD_FAILED,
    VERIFICATION_FAILED,
    SIGNATURE_MISMATCH,
    INSTALL_FAILED,
}

/**
 * Indicate why the auto-updater was disabled.
 *
 * @property USER_OVERRIDE Disabled because of user configuration.
 * @property MAJOR_IS_NEWER Disabled because of current build major version is higher than what is currently offered by updater source.
 */
enum class UpdateDisabledReason {
    /** Disabled because of current build major version is higher than what is currently offered by updater source. */
    MAJOR_IS_NEWER,
}

data class ChangelogState(
    val commits: List<GitHubCommit> = emptyList(),
    val currentBuildNumber: Int = 0,
    val latestBuildNumber: Int = 0,
)

/** Indicates whether an inherited Lawnchair contributor is active or idle. */
enum class ContributorStatus {
    Active,
    Idle,
}
