package com.getinfinitary.app

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.scrollBy
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.getinfinitary.kit.PhoneContract
import com.getinfinitary.kit.capability
import com.getinfinitary.kit.PhoneLook as LookChoice
import com.getinfinitary.kit.PhoneFormats
import com.getinfinitary.kit.PhoneGoogle
import com.getinfinitary.kit.PhoneMessages
import com.getinfinitary.kit.PhoneOwnTheme
import com.getinfinitary.kit.PhoneReach
import com.getinfinitary.kit.PhoneSecrets
import com.getinfinitary.kit.PhoneSession
import com.getinfinitary.kit.PhoneAutomationPage
import com.getinfinitary.kit.PhoneIntelligencePage
import com.getinfinitary.kit.PhoneProjectsPage
import com.getinfinitary.kit.PhoneRulePage
import com.getinfinitary.kit.PhoneRunbooksPage
import com.getinfinitary.kit.PhoneSettings
import com.getinfinitary.kit.PhoneSettingsPlace
import com.getinfinitary.kit.PhoneUsagePage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private enum class SettingsPage(val section: PhoneSettings.Section? = null) {
    List, Computer, Appearance, Integrations, Devices,
    Projects(PhoneSettings.Section.Projects),
    Intelligence(PhoneSettings.Section.Intelligence),
    Runbooks(PhoneSettings.Section.Runbooks),
    Usage(PhoneSettings.Section.Usage),
    Automation(PhoneSettings.Section.Automation),
    ;

    /** How often the open page reads again on its own, as often as the computer's own page does; null reads only on a change. */
    val readsEvery: Long?
        get() = when (this) {
            Intelligence -> 10_000
            Automation -> 30_000
            else -> null
        }
}

/** What opens over one of the computer's pages: one automation, its review before it turns on, or one project. */
private sealed interface SettingsDetail : java.io.Serializable {
    val id: String

    data class Rule(override val id: String) : SettingsDetail
    data class Review(override val id: String) : SettingsDetail
    data class Project(override val id: String) : SettingsDetail
}

/**
 * Settings, the iPhone's `PhoneSettingsSheet` with what this phone does: Your computer (Leave and Forget), Appearance
 * (the computer's crew grouping, theme, text size, language), Integrations (Google's sign-in on the computer), Devices
 * (This phone, what it may do, and Secrets approvals while the computer offers them), the computer's own Projects,
 * Intelligence, Runbooks, Usage and Automation pages in its own words (`SettingsPages.kt`), Notifications, and General:
 * the version, the computer's own update and the privacy policy. A page opens over the list and back, Escape or its Back returns to it.
 */
@Composable
fun SettingsSheet(
    home: PhoneHome, session: PhoneSession, appearance: PhoneAppearance?, google: PhoneGoogle?, frosted: Boolean,
    /**
     * Where a panel opened Settings: Appearance, Integrations or Devices opens while its row shows, one of the computer's
     * own pages once it is read, with the rule or project its item names; otherwise the list.
     */
    opening: PhoneSettingsPlace? = null,
    onClose: () -> Unit,
) {
    val palette = LocalPalette.current
    val mac by session.mac.collectAsState()
    val reach by session.reach.collectAsState()
    val overTailscale by session.overTailscale.collectAsState()
    val googleState = google?.state?.collectAsState()?.value
    val secrets = LocalSecrets.current
    secrets?.approvals?.collectAsState()?.value
    val approves = secrets != null && secrets.standing != PhoneSecrets.Standing.Unavailable
    var page by rememberSaveable {
        mutableStateOf(
            when {
                opening?.section == PhoneSettingsPlace.Section.Appearance && appearance != null -> SettingsPage.Appearance
                opening?.section == PhoneSettingsPlace.Section.Integrations && googleState?.read == true -> SettingsPage.Integrations
                opening?.section == PhoneSettingsPlace.Section.Devices -> SettingsPage.Devices
                else -> SettingsPage.entries.firstOrNull { it.section != null && it.section.name == opening?.section?.name } ?: SettingsPage.List
            },
        )
    }
    val context = LocalContext.current
    // The window's strings name the language the person picked; a window made again after they pick another words the
    // next page in it.
    remember(context) { SettingsScript.shared(context) }
    val settings = remember(session) { home.settings(session) }
    var path by rememberSaveable { mutableStateOf(listOf<SettingsDetail>()) }
    val detail = path.lastOrNull()
    val settingsRead = settings?.read?.collectAsState()?.value == true
    val pages = SettingsPages(
        settings?.projects?.collectAsState()?.value, settings?.intelligence?.collectAsState()?.value,
        settings?.runbooks?.collectAsState()?.value, settings?.usage?.collectAsState()?.value,
        settings?.automation?.collectAsState()?.value,
    )
    val rule = settings?.rule?.collectAsState()?.value
    val changesOff by session.changesOff.collectAsState()
    val settingsRevision by session.settingsRevision.collectAsState()
    val board by session.taskBoard.collectAsState()
    fun shown(of: SettingsPage) = settingsRead && pages.of(of) != null
    val back = {
        settings?.clearProblem()
        if (path.isNotEmpty()) path = path.dropLast(1) else page = SettingsPage.List
        if (path.none { it !is SettingsDetail.Project }) settings?.closeRule()
    }
    val scope = rememberCoroutineScope()
    fun openPage(to: SettingsPage) { settings?.clearProblem(); path = emptyList(); settings?.closeRule(); page = to }
    fun open(to: SettingsDetail, over: Boolean = false) {
        settings?.clearProblem()
        if (to is SettingsDetail.Project || over) { path = if (over) path + to else listOf(to); return }
        // A rule's page opens once its reading is drawn: the sheet takes the height of what it shows, and an empty page
        // for a moment would leave it sitting low once the page fills in.
        val from = page
        scope.launch {
            val shown = settings ?: return@launch
            shown.openRule(to.id)
            if (page == from && path.isEmpty() && shown.rule.value?.id == to.id) path = listOf(to)
        }
    }
    // Turning a draft on drops its review from the reading, which leaves the review page's own scope, so the sheet's scope waits for the answer.
    fun turnOn(id: String) {
        scope.launch { if (settings?.turnOn() == true && path.lastOrNull() == SettingsDetail.Review(id)) back() }
    }
    // A panel's item opens its rule's or project's page over the section it opened, once, not again in a window made anew,
    // and only after reading that section afresh: a rule's page builds from the rules Automation's reading saved, and a
    // reading kept from an earlier open may predate the rule the panel shows.
    var itemOpened by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        val section = page.section
        if (itemOpened || section == null || opening?.detail == null) return@LaunchedEffect
        settings?.refresh(section)
        itemOpened = true
        // A person who left the section while it read has gone elsewhere on purpose.
        if (page.section != section || path.isNotEmpty()) return@LaunchedEffect
        when (val item = opening.detail) {
            is PhoneSettingsPlace.Detail.Rule -> open(SettingsDetail.Rule(item.id))
            is PhoneSettingsPlace.Detail.Project -> open(SettingsDetail.Project(item.id))
            null -> {}
        }
    }
    // Integrations shows once the computer answered its connections; one that cannot hides it.
    LaunchedEffect(google, reach) { if (reach == PhoneReach.InReach) google?.refresh() }
    // A page the computer stopped answering leaves for the list.
    LaunchedEffect(googleState?.read) { if (page == SettingsPage.Integrations && googleState?.read != true) page = SettingsPage.List }
    LaunchedEffect(page, settingsRead, pages) {
        if (page.section != null && settingsRead && pages.of(page) == null) { path = emptyList(); settings?.closeRule(); page = SettingsPage.List }
    }
    // A project the Projects reading does not hold, one removed on the computer or a panel's item naming another, shows
    // Projects' list, as the iPhone's does.
    val projectGone = (detail as? SettingsDetail.Project)?.let { open -> pages.projects?.projects?.none { it.id == open.id } } == true
    LaunchedEffect(projectGone) { if (projectGone) path = emptyList() }
    // Reads what the open page shows: at once as it opens, once after a burst of changes settles, and again as often
    // as the computer's own page does; the list reads every page for its one-line summaries. It reads again as the
    // computer comes into reach and on what the computer says changed, and Usage on new work too; out of reach each
    // page keeps its last reading.
    val followed = remember { mutableStateOf<Pair<SettingsPage, SettingsDetail?>?>(null) }
    LaunchedEffect(settings, page, detail, reach, settingsRevision, if (page == SettingsPage.Usage) board?.seq else null) {
        if (settings == null || reach != PhoneReach.InReach) return@LaunchedEffect
        val place = page to detail
        if (followed.value == place) delay(400)
        followed.value = place
        val section = page.section
        if (page == SettingsPage.List) { settings.refresh(); return@LaunchedEffect }
        if (section == null) return@LaunchedEffect
        settings.refresh(section)
        val wait = page.readsEvery ?: return@LaunchedEffect
        while (true) {
            delay(wait)
            settings.refresh(section)
        }
    }

    PhoneSheet(frosted, onClose = { if (page == SettingsPage.List) onClose() else back() }, tall = true) {
        BackHandler(enabled = page != SettingsPage.List, onBack = back)
        // Each page opens at its top, whatever the page it came from was scrolled to.
        val scroll = key(page, path.size) { rememberScrollState() }
        Column(
            // A scroll by TalkBack or another accessibility service moves only the page: through the sheet's nested
            // scrolling, what a scroll up past the top could not use would drag the sheet down and leave it there, even
            // off the screen.
            Modifier.fillMaxWidth()
                .semantics { scrollBy { _, y -> scope.launch { scroll.scrollBy(y) }; true } }
                .verticalScroll(scroll)
                .padding(horizontal = PhoneTheme.space4)
                .padding(bottom = PhoneTheme.space5).testTag("settings-sheet"),
            verticalArrangement = Arrangement.spacedBy(PhoneTheme.space3),
        ) {
            if (page != SettingsPage.List) {
                Row(
                    Modifier.clip(RoundedCornerShape(PhoneTheme.controlRadius)).clickable(role = Role.Button, onClick = back)
                        .padding(vertical = PhoneTheme.space2).testTag("settings-back"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(PhoneIcons.chevronLeft, contentDescription = null, tint = palette.accent, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(PhoneTheme.space2))
                    Text(PhoneMessages.`phoneSettingsBack`(), style = PhoneFonts.callout, color = palette.accent)
                }
            }
            when (page) {
                SettingsPage.List -> {
                    Heading(PhoneMessages.`phoneCommonSettings`())
                    val look = appearance?.look?.collectAsState()?.value ?: LookChoice.Device
                    val ownThemes = appearance?.ownThemes?.collectAsState()?.value.orEmpty()
                    Group {
                        SettingsRow(
                            PhoneMessages.`phoneComputerTitle`(),
                            PhoneMessages.`phoneSettingsComputerSummary`(`computer` = mac.name, `reach` = if (session.isSample) PhoneMessages.`phoneSampleReach`() else reachWords(reach, overTailscale)),
                            PhoneIcons.computer, "settings-computer",
                        ) { page = SettingsPage.Computer }
                        if (appearance != null) {
                            SettingsRow(
                                PhoneMessages.`phoneSettingsAppearance`(),
                                PhoneMessages.`phoneSettingsThemeSummary`(`theme` = lookWords(look, ownThemes)),
                                PhoneIcons.palette, "settings-appearance",
                            ) { page = SettingsPage.Appearance }
                        }
                        for (section in SettingsPage.entries.filter { it.section != null && shown(it) }) {
                            SettingsRow(section.title, pages.of(section)?.summary.orEmpty(), null, "settings-${section.name.lowercase()}") {
                                openPage(section)
                            }
                        }
                        if (googleState?.read == true) {
                            SettingsRow(
                                PhoneMessages.`phoneSettingsIntegrations`(),
                                PhoneMessages.`phoneSettingsGoogleSummary`(
                                    `account` = googleState.row?.let { it.account ?: PhoneMessages.`phoneSettingsGoogleSignedIn`() }
                                        ?: PhoneMessages.`phoneSettingsGoogleSignedOut`(),
                                ),
                                PhoneIcons.plug, "settings-integrations",
                            ) { page = SettingsPage.Integrations }
                        }
                        // Devices is always listed, as on the iPhone: its page says what this phone may do.
                        SettingsRow(
                            PhoneMessages.`phoneSettingsDevices`(), PhoneMessages.`phoneSettingsThisPhone`(),
                            PhoneIcons.phone, "settings-devices",
                        ) { page = SettingsPage.Devices }
                    }
                    val pushes = home.pushes
                    if (pushes != null && !session.isSample) Group { CardAlertsSettings(pushes, session) }
                    Heading(PhoneMessages.`phoneSettingsGeneral`())
                    Group {
                        Text(
                            PhoneMessages.`phoneSettingsVersion`(`version` = appVersion(LocalContext.current)),
                            style = PhoneFonts.callout, color = palette.secondary,
                            modifier = Modifier.padding(start = PhoneTheme.space3, top = PhoneTheme.space3, end = PhoneTheme.space3)
                                .testTag("settings-version"),
                        )
                        if (!session.isSample && session.homeUpdates) {
                            Box(Modifier.padding(horizontal = PhoneTheme.space3).padding(top = PhoneTheme.space3)) {
                                HomeUpdateControls(session, row = true)
                            }
                        }
                        PrivacyPolicyLink()
                    }
                }
                SettingsPage.Computer -> {
                    Heading(PhoneMessages.`phoneComputerTitle`())
                    // A switch or Add another closes Settings and takes this computer's place off screen in the same
                    // frame, so the place keeps this page unless it goes back to the list first; Settings would
                    // otherwise open on Your computer the next time this computer shows.
                    ComputerPanel(home, session) { page = SettingsPage.List; onClose() }
                }
                SettingsPage.Integrations -> if (google != null) {
                    Heading(PhoneMessages.`phoneSettingsIntegrations`())
                    GoogleSection(session, google)
                }
                SettingsPage.Devices -> {
                    Heading(PhoneMessages.`phoneSettingsDevices`())
                    Text(PhoneMessages.`phoneSettingsThisPhone`(), style = PhoneFonts.headline, color = palette.text)
                    val changesOff by session.changesOff.collectAsState()
                    Text(session.capability(changesOff), style = PhoneFonts.callout, color = palette.secondary, modifier = Modifier.testTag("this-phone-capability"))
                    Text(PhoneMessages.`phoneSettingsConversationStays`(), style = PhoneFonts.callout, color = palette.secondary)
                    if (secrets != null && approves) ApprovalsSection(session, secrets)
                }
                SettingsPage.Appearance -> if (appearance != null) {
                    Heading(PhoneMessages.`phoneSettingsAppearance`())
                    AppearancePage(session, appearance, mac.name)
                }
                else -> if (settings != null) {
                    ComputerSettingsPage(page, detail, pages, rule, settings, changes = changesOff == null, open = { to, over -> open(to, over) }, turnOn = { turnOn(it) }, back = back)
                }
            }
        }
    }
}

@Composable
private fun AppearancePage(session: PhoneSession, appearance: PhoneAppearance, computer: String) {
    val palette = LocalPalette.current
    val context = LocalContext.current
    val look by appearance.look.collectAsState()
    val ownThemes by appearance.ownThemes.collectAsState()
    val device = deviceName(context)

    CrewGrouping(session, computer)
    Text(PhoneMessages.`phoneSettingsTheme`(), style = PhoneFonts.headline, color = palette.text)
    ThemeTiles(look, ownThemes, appearance::choose, appearance::step)
    Text(PhoneMessages.`phoneSettingsThemeScope`(`computer` = computer, `device` = device), style = PhoneFonts.caption, color = palette.secondary)

    Spacer(Modifier.height(PhoneTheme.space2))
    Text(PhoneMessages.`phoneSettingsTextSize`(), style = PhoneFonts.headline, color = palette.text)
    Text(
        PhoneMessages.`phoneSettingsTextSizeScopeAndroid`(), style = PhoneFonts.callout, color = palette.secondary,
        modifier = Modifier.testTag("settings-text-size"),
    )

    Spacer(Modifier.height(PhoneTheme.space2))
    Text(PhoneMessages.`settingsLanguage`(), style = PhoneFonts.headline, color = palette.text)
    // Android 13 gave each app its own language, on the app's page in Settings; earlier versions use the phone's.
    val ownLanguage = Build.VERSION.SDK_INT >= 33
    Text(
        if (ownLanguage) PhoneMessages.`phoneSettingsLanguageScope`(`computer` = computer, `device` = device)
        else PhoneMessages.`phoneSettingsLanguageFollowsAndroid`(`computer` = computer),
        style = PhoneFonts.callout, color = palette.secondary,
    )
    // The language Android picked the app's words from, which each language's strings.xml names; a phone language the
    // catalog lacks reads English, as the app then speaks it (docs/android-build.md, "Words").
    val language = PhoneFormats.languageName(context.getString(R.string.catalog_language))
    Group {
        SettingsRow(language, PhoneMessages.`phoneSettingsLanguageOpen`(), icon = null, tag = "settings-language") {
            val intent = if (ownLanguage) {
                Intent(Settings.ACTION_APP_LOCALE_SETTINGS, Uri.fromParts("package", context.packageName, null))
            } else Intent(Settings.ACTION_LOCALE_SETTINGS)
            try {
                context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (_: ActivityNotFoundException) {
                context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
    }
    SwipeToDecide(appearance, device)
    LocalFoldPrefs.current?.let { FoldSplit(it) }
}

/**
 * Swipe to decide, the iPhone's switch under Appearance (docs/android.md, "Swipe to decide"): off by default and kept on
 * this phone alone, never sent to the computer. The whole row turns it, so a tap or Enter on its words does as the switch.
 */
@Composable
private fun SwipeToDecide(appearance: PhoneAppearance, device: String) {
    val palette = LocalPalette.current
    val on by appearance.swipeToDecide.collectAsState()
    val words = PhoneMessages.`phoneSettingsSwipeToDecide`()
    Spacer(Modifier.height(PhoneTheme.space2))
    Column(verticalArrangement = Arrangement.spacedBy(PhoneTheme.space2)) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .toggleable(value = on, role = Role.Switch, onValueChange = appearance::swipeToDecide)
                .testTag("phone-swipe-to-decide"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(words, style = PhoneFonts.headline, color = palette.text, modifier = Modifier.weight(1f))
            Switch(
                checked = on, onCheckedChange = null,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = palette.onAccent, checkedTrackColor = palette.accent,
                    uncheckedThumbColor = palette.secondary, uncheckedTrackColor = palette.panel, uncheckedBorderColor = palette.lineStrong,
                ),
            )
        }
        Text(PhoneMessages.`phoneSettingsSwipeToDecideScope`(`device` = device), style = PhoneFonts.callout, color = palette.secondary)
    }
}

/**
 * Split at the fold, this device's own switch (docs/android.md, "Tablets and foldables"): on from the start, shown once the
 * device has shown a fold, and saved beside Theme, never sent to the computer. Off, the layout heeds no fold, so an open
 * foldable lays out as a tablet does.
 */
@Composable
private fun FoldSplit(prefs: PhoneFoldPrefs) {
    val palette = LocalPalette.current
    val seen by prefs.seen.collectAsState()
    val split by prefs.split.collectAsState()
    if (!seen) return
    val words = PhoneMessages.`phoneSettingsFoldSplit`()
    Spacer(Modifier.height(PhoneTheme.space2))
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(words, style = PhoneFonts.headline, color = palette.text, modifier = Modifier.weight(1f))
        Switch(
            checked = split,
            onCheckedChange = prefs::split,
            colors = SwitchDefaults.colors(
                checkedThumbColor = palette.onAccent, checkedTrackColor = palette.accent,
                uncheckedThumbColor = palette.secondary, uncheckedTrackColor = palette.panel, uncheckedBorderColor = palette.lineStrong,
            ),
            modifier = Modifier.testTag("phone-fold-split").semantics { contentDescription = words },
        )
    }
    Text(PhoneMessages.`phoneSettingsFoldSplitScopeAndroid`(), style = PhoneFonts.callout, color = palette.secondary)
}

/**
 * Group crew animation by project is the computer's own switch (docs/android.md, "Grouping the crew by project"), shown
 * as the computer shows it and where it shows it, ahead of Theme: once the computer reads the switch and two projects of
 * the person's own are on its board, or once it is on. Turning it changes the computer's setting, so its scene and every
 * phone's follow.
 */
@Composable
private fun CrewGrouping(session: PhoneSession, computer: String) {
    val palette = LocalPalette.current
    val scope = rememberCoroutineScope()
    val groups by session.homeGroupsCrew.collectAsState()
    val grouping by session.crewGrouping.collectAsState()
    val board by session.taskBoard.collectAsState()
    val reach by session.reach.collectAsState()
    val access by session.access.collectAsState()
    var problem by remember { mutableStateOf<String?>(null) }
    val own = board?.projects.orEmpty().count { project -> project.archived != true && project.repo?.let { it.kind != "personal" } == true }
    if (!groups || (grouping != "project" && own < 2)) return
    val words = PhoneMessages.`phoneSettingsCrewGrouping`()
    fun turn(on: Boolean) {
        if (!session.canChange) return
        problem = null
        scope.launch {
            try { session.setCrewGrouping(if (on) "project" else "computer") }
            catch (error: CancellationException) { throw error } catch (error: Exception) { problem = error.message }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(PhoneTheme.space2)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(words, style = PhoneFonts.headline, color = palette.text, modifier = Modifier.weight(1f))
            Switch(
                checked = grouping == "project",
                onCheckedChange = ::turn,
                enabled = reach == PhoneReach.InReach && access == "full",
                colors = SwitchDefaults.colors(
                    checkedThumbColor = palette.onAccent, checkedTrackColor = palette.accent,
                    uncheckedThumbColor = palette.secondary, uncheckedTrackColor = palette.panel, uncheckedBorderColor = palette.lineStrong,
                ),
                modifier = Modifier.testTag("phone-crew-grouping").semantics { contentDescription = words },
            )
        }
        Text(PhoneMessages.`phoneSettingsCrewGroupingScope`(`computer` = computer), style = PhoneFonts.callout, color = palette.secondary)
        problem?.let { Text(it, style = PhoneFonts.callout, color = palette.danger, modifier = Modifier.testTag("phone-crew-grouping-problem")) }
    }
    Spacer(Modifier.height(PhoneTheme.space2))
}

/**
 * Theme as one group of tiles, as on the computer: Device, Dark, Light and each built-in theme under its maker's name,
 * then the person's own under Yours, each a small window in its own colors. A tap applies the pick at once; with the
 * group focused, the arrow keys move the pick.
 */
@Composable
private fun ThemeTiles(look: LookChoice, ownThemes: List<PhoneOwnTheme>, choose: (LookChoice) -> Unit, step: (Int) -> Unit) {
    val palette = LocalPalette.current
    Column(
        Modifier.fillMaxWidth().testTag("phone-theme").onKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
            when (event.key) {
                Key.DirectionLeft, Key.DirectionUp -> { step(-1); true }
                Key.DirectionRight, Key.DirectionDown -> { step(1); true }
                else -> false
            }
        }.focusable(),
        verticalArrangement = Arrangement.spacedBy(PhoneTheme.space3),
    ) {
        TileGrid(LookChoice.all, look, ownThemes, choose)
        if (ownThemes.isNotEmpty()) {
            Text(
                PhoneMessages.`settingsAppearanceThemeYours`(), style = PhoneFonts.callout, color = palette.secondary,
                modifier = Modifier.semantics { heading() }.testTag("phone-theme-yours"),
            )
            TileGrid(ownThemes.map { LookChoice.Own(it.id) }, look, ownThemes, choose)
        }
    }
}

@Composable
private fun TileGrid(choices: List<LookChoice>, look: LookChoice, ownThemes: List<PhoneOwnTheme>, choose: (LookChoice) -> Unit) {
    val palette = LocalPalette.current
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val gap = PhoneTheme.space2
        // A tile widens with the font scale, so a theme's name keeps whole words at the phone's largest text.
        val tile = 96.dp * LocalDensity.current.fontScale
        val columns = maxOf(1, ((maxWidth + gap) / (tile + gap)).toInt())
        val width = (maxWidth - gap * (columns - 1)) / columns
        Column(verticalArrangement = Arrangement.spacedBy(gap)) {
            for (row in choices.chunked(columns)) {
                Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                    for (choice in row) {
                        val chosen = choice == look
                        val words = lookWords(choice, ownThemes)
                        Column(
                            Modifier.width(width).clip(RoundedCornerShape(PhoneTheme.controlRadius))
                                .background(if (chosen) palette.accentDim else palette.panel.copy(alpha = 0f))
                                .border(1.dp, if (chosen) palette.accent else palette.line, RoundedCornerShape(PhoneTheme.controlRadius))
                                .clickable(role = Role.RadioButton) { choose(choice) }
                                .semantics { contentDescription = words; selected = chosen }
                                .padding(PhoneTheme.space2).testTag("phone-theme-${choice.raw}"),
                            verticalArrangement = Arrangement.spacedBy(PhoneTheme.space2),
                        ) {
                            Swatch(choice, ownThemes)
                            Text(words, style = PhoneFonts.caption, color = if (chosen) palette.text else palette.secondary,
                                maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}

/** A small window in a theme's own colors; Device shows Dark and Light side by side, as it follows the phone. */
@Composable
private fun Swatch(choice: LookChoice, ownThemes: List<PhoneOwnTheme>) {
    val shape = RoundedCornerShape(6.dp)
    when (choice) {
        LookChoice.Device -> Row(Modifier.fillMaxWidth().clip(shape)) {
            Box(Modifier.weight(1f)) { Window(PhonePalette.Dark, RoundedCornerShape(0.dp), half = true) }
            Box(Modifier.weight(1f)) { Window(PhonePalette.Light, RoundedCornerShape(0.dp), half = true) }
        }
        LookChoice.Dark -> Window(PhonePalette.Dark, shape)
        LookChoice.Light -> Window(PhonePalette.Light, shape)
        is LookChoice.Theme -> Window(choice.theme.palette, shape)
        is LookChoice.Own -> {
            val theme = ownThemes.firstOrNull { it.id == choice.id }
            val base = if (theme?.isDark != false) PhonePalette.Dark else PhonePalette.Light
            Window(theme?.let { PhonePalette.of(it.tokens, base, ::cssColor) } ?: base, shape)
        }
    }
}

/** The window's background, a card with a line of words, and the calm, working and person's colors. */
@Composable
private fun Window(palette: PhonePalette, shape: RoundedCornerShape, half: Boolean = false) {
    Box(
        Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(shape).background(palette.background).border(1.dp, palette.line, shape)
            .padding(6.dp),
        contentAlignment = Alignment.BottomStart,
    ) {
        Row(
            Modifier.fillMaxWidth().background(palette.surface, RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 5.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.weight(1f).height(3.dp).background(palette.text, CircleShape))
            if (!half) {
                Box(Modifier.size(8.dp).background(palette.accent, CircleShape))
                Box(Modifier.size(8.dp).background(palette.hot, CircleShape))
                Box(Modifier.size(8.dp).background(palette.captain, CircleShape))
            } else Box(Modifier.size(8.dp).background(palette.accent, CircleShape))
        }
    }
}

/**
 * General's last row, the published privacy policy in the phone's browser, as the iPhone's General ends; Google Play asks
 * for the policy inside the app as well as on its listing.
 */
@Composable
private fun PrivacyPolicyLink() {
    val palette = LocalPalette.current
    // A phone with no app for https links makes openUri throw; the press then does nothing.
    val links = LocalUriHandler.current
    Text(
        PhoneMessages.`phoneSettingsPrivacy`(), style = PhoneFonts.callout, color = palette.accent,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .clickable(role = Role.Button) { runCatching { links.openUri(PhoneContract.privacyPolicyPage) } }
            .padding(horizontal = PhoneTheme.space3, vertical = PhoneTheme.space2).wrapContentHeight(Alignment.CenterVertically)
            .testTag("privacy-policy"),
    )
}

@Composable
private fun Heading(words: String) {
    Text(words, style = PhoneFonts.title, color = LocalPalette.current.text, modifier = Modifier.semantics { heading() })
}

@Composable
private fun Group(content: @Composable () -> Unit) {
    val palette = LocalPalette.current
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(PhoneTheme.cardRadius)).background(palette.raised)
            .border(1.dp, palette.line, RoundedCornerShape(PhoneTheme.cardRadius)),
    ) { content() }
}

@Composable
private fun SettingsRow(title: String, detail: String, icon: androidx.compose.ui.graphics.vector.ImageVector?, tag: String, open: () -> Unit) {
    val palette = LocalPalette.current
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = open).padding(PhoneTheme.space3).testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = palette.text, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(PhoneTheme.space3))
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = PhoneFonts.body, color = palette.text)
            Text(detail, style = PhoneFonts.caption, color = palette.secondary, maxLines = 2)
        }
        Icon(PhoneIcons.chevronRight, contentDescription = null, tint = palette.muted, modifier = Modifier.size(16.dp))
    }
}

/** An own theme under the name the person gave it; every other choice under its own words. */
internal fun lookWords(look: LookChoice, ownThemes: List<PhoneOwnTheme>): String =
    (look as? LookChoice.Own)?.let { own -> ownThemes.firstOrNull { it.id == own.id }?.name } ?: look.words

internal fun reachWords(reach: PhoneReach, overTailscale: Boolean): String = when {
    reach != PhoneReach.InReach -> PhoneMessages.`phoneReachOutOfReach`()
    overTailscale -> PhoneMessages.`phoneReachLiveTailscale`()
    else -> PhoneMessages.`phoneReachLive`()
}

private fun appVersion(context: Context): String =
    runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "0.0.0"

/** The computer's five pages as last read, null for one it has not answered. */
private data class SettingsPages(
    val projects: PhoneProjectsPage?, val intelligence: PhoneIntelligencePage?, val runbooks: PhoneRunbooksPage?,
    val usage: PhoneUsagePage?, val automation: PhoneAutomationPage?,
) {
    fun of(page: SettingsPage): Summarized? = when (page) {
        SettingsPage.Projects -> projects?.let { Summarized(it.summary) }
        SettingsPage.Intelligence -> intelligence?.let { Summarized(it.summary) }
        SettingsPage.Runbooks -> runbooks?.let { Summarized(it.summary) }
        SettingsPage.Usage -> usage?.let { Summarized(it.summary) }
        SettingsPage.Automation -> automation?.let { Summarized(it.summary) }
        else -> null
    }

    data class Summarized(val summary: String)
}

private val SettingsPage.title: String
    get() = when (this) {
        SettingsPage.Projects -> PhoneMessages.`panelSettingsProjects`()
        SettingsPage.Intelligence -> PhoneMessages.`panelSettingsIntelligence`()
        SettingsPage.Runbooks -> PhoneMessages.`panelSettingsRunbooks`()
        SettingsPage.Usage -> PhoneMessages.`panelSettingsUsage`()
        SettingsPage.Automation -> PhoneMessages.`panelSettingsAutomation`()
        else -> ""
    }

/** One of the computer's own pages, or what opens over it, as the computer last answered it. */
@Composable
private fun ComputerSettingsPage(
    page: SettingsPage, detail: SettingsDetail?, pages: SettingsPages, rule: PhoneRulePage?, settings: PhoneSettings, changes: Boolean,
    open: (SettingsDetail, Boolean) -> Unit, turnOn: (String) -> Unit, back: () -> Unit,
) {
    when (detail) {
        is SettingsDetail.Rule -> rule?.takeIf { it.id == detail.id }?.let { shown ->
            RulePage(shown, settings, changes) { open(SettingsDetail.Review(shown.id), true) }
        }
        is SettingsDetail.Review -> rule?.takeIf { it.id == detail.id }?.let { shown ->
            // The reading that answers Turn on has no review left, and the page leaves only once Turn on returns; until
            // then it keeps the review it showed, so the sheet never shrinks to an empty page.
            val kept = remember(detail.id) { arrayOfNulls<PhoneRulePage.Review>(1) }
            (shown.review?.also { kept[0] = it } ?: kept[0])?.let { review ->
                RuleReviewPage(shown, review, settings, changes, turnOn = { turnOn(shown.id) }, back = back)
            }
        }
        is SettingsDetail.Project -> pages.projects?.projects?.firstOrNull { it.id == detail.id }?.let { ProjectPage(it, settings, changes) }
        null -> {
            Heading(page.title)
            when (page) {
                SettingsPage.Projects -> pages.projects?.let { ProjectsPage(it) { id -> open(SettingsDetail.Project(id), false) } }
                SettingsPage.Intelligence -> pages.intelligence?.let { IntelligencePage(it) }
                SettingsPage.Runbooks -> pages.runbooks?.let { RunbooksPage(it, settings, changes) }
                SettingsPage.Usage -> pages.usage?.let { UsagePage(it, settings) }
                SettingsPage.Automation -> pages.automation?.let { automation ->
                    AutomationPage(
                        automation, settings, changes,
                        open = { id -> open(SettingsDetail.Rule(id), false) },
                        review = { id -> open(SettingsDetail.Review(id), false) },
                    )
                }
                else -> Unit
            }
        }
    }
}
