<script setup>
import { inject, onMounted, onUnmounted, ref, computed, useTemplateRef } from 'vue';
import { FontAwesomeIcon } from '@fortawesome/vue-fontawesome';
import { useClient, useAuthoringClient, setDelegateUser, getBrowserTimeZone } from '../../composables/client.js';
import { statusLabel, STATUS_REFRESH_INTERVAL } from '../../composables/external-variable-service-status.js';
import { setProjectSpeakers, speakersDiffer } from '../../composables/project-speakers.js';
import { useStateManagement } from '../../composables/state-management.js';
import DialogueBrowser from '../partials/DialogueBrowser.vue';
import ConfigureProjectModal from '../partials/ConfigureProjectModal.vue';
import PublishProjectWizardModal from '../partials/PublishProjectWizardModal.vue';
import ImportScriptsModal from '../partials/ImportScriptsModal.vue';
import ImportTranslationsModal from '../partials/ImportTranslationsModal.vue';
import SetDelegateUserModal from '../partials/SetDelegateUserModal.vue';
import DelegateConfirmModal from '../partials/DelegateConfirmModal.vue';
import ModeBar from '../partials/ModeBar.vue';
import TechnicalInfoModal from '../partials/TechnicalInfoModal.vue';
import HeaderMenuItem from '../widgets/HeaderMenuItem.vue';
import DialogueWorkspace from '../partials/DialogueWorkspace.vue';
import ResizablePanels from '../widgets/ResizablePanels.vue';
import VariableBrowser from '../partials/VariableBrowser.vue';
import { DLB_APP_MODE_LIVE, DLB_APP_MODE_DRAFT } from '../../StudioClientState.js';
import { showError } from '../../composables/error-toast.js';
import { describeError } from '../../composables/error-message.js';
import { downloadBlob } from '../../composables/download-blob.js';

const config = inject('config');
const state = inject('state');
const client = useClient();
const authoringClient = useAuthoringClient();
const stateManagement = useStateManagement();

const panels = useTemplateRef('panels');
const dialogueWorkspace = useTemplateRef('dialogue-workspace');
const variableBrowser = useTemplateRef('variable-browser');
const dialogueBrowser = useTemplateRef('dialogue-browser');

const appVersion = __APP_VERSION__;
onUnmounted(() => {
    document.removeEventListener('click', onClickOutsideMenus);
    window.removeEventListener('focus', refreshEvsStatus);
    document.removeEventListener('visibilitychange', refreshEvsStatus);
});
// The browser only ever talks to this page's own origin; the Web Service sits behind the BFF
// proxy and has no browser-visible host/port of its own to report. So the connection info just
// states whether the Web Service is reachable (through the proxy) and which version answered.
const connectionInfo = ref('Not connected.');
const showTechnicalInfo = ref(false);

// Whether the Web Service's External Variable Service is running (#430). Asked when the page
// opens and whenever Studio comes back into view, at most every STATUS_REFRESH_INTERVAL: never on
// a timer, which would keep an idle session alive for as long as Studio is open.
const evsStatus = ref(null);
let evsStatusAskedAt = 0;
const evsStatusLabel = computed(() => statusLabel(evsStatus.value, getBrowserTimeZone()));

function refreshEvsStatus() {
    if (document.visibilityState === 'hidden') return;
    if (Date.now() - evsStatusAskedAt < STATUS_REFRESH_INTERVAL) return;
    evsStatusAskedAt = Date.now();
    // Inside a promise, so nothing this throws can stop the rest of the page from loading.
    Promise.resolve()
        .then(() => authoringClient.getExternalVariableServiceStatus())
        .then((status) => { evsStatus.value = status; })
        .catch(() => { evsStatus.value = null; });
}

onMounted(() => {
    document.addEventListener('click', onClickOutsideMenus);
    refreshEvsStatus();
    window.addEventListener('focus', refreshEvsStatus);
    document.addEventListener('visibilitychange', refreshEvsStatus);
    panels.value.selectMobileTab(0);
    client.getServerInfo()
        .then((info) => {
            connectionInfo.value = `Connected to Web Service v${info.serviceVersion}.`;
        })
        .catch(() => {
            connectionInfo.value = 'Could not connect to the Web Service.';
        });

    // MainPage only ever mounts once a project is selected (see App.vue), so this always runs
    // exactly once per project — fetch it both to backfill the displayName (only the slug is
    // persisted in the state.selectedProject cookie, so a project restored from a page reload
    // starts out without one) and to seed the unpublished-metadata-changes indicator.
    if (state.value.selectedProject) {
        const slug = state.value.selectedProject.slug;
        authoringClient.getProject(slug)
            .then((project) => {
                state.value.selectedProject = { slug: project.slug, displayName: project.latestVersion?.displayName ?? project.draftDisplayName ?? project.slug, latestVersion: project.latestVersion ?? null };
                refreshProjectMetadataChanged(project);
                // Live Mode has nothing to run before the project's first publish.
                if (!project.latestVersion && state.value.mode === DLB_APP_MODE_LIVE) selectMode(DLB_APP_MODE_DRAFT);
            })
            .catch(() => { /* keep the slug-only project; header just shows the slug */ });
    }
});

const projectMenuOpen = ref(false);
const projectMenuRef = ref(null);
const projectMenuPos = ref({ top: 0, left: 0 });

function toggleProjectMenu() {
    if (!projectMenuOpen.value && projectMenuRef.value) {
        const rect = projectMenuRef.value.getBoundingClientRect();
        projectMenuPos.value = { top: rect.bottom, left: rect.left };
    }
    projectMenuOpen.value = !projectMenuOpen.value;
}

function closeProjectMenu() {
    projectMenuOpen.value = false;
}

const userMenuOpen = ref(false);
const userMenuRef = ref(null);
const userMenuPos = ref({ top: 0, left: 0 });

function toggleUserMenu() {
    if (!userMenuOpen.value && userMenuRef.value) {
        const rect = userMenuRef.value.getBoundingClientRect();
        userMenuPos.value = { top: rect.bottom, left: rect.left };
    }
    userMenuOpen.value = !userMenuOpen.value;
}

function closeUserMenu() {
    userMenuOpen.value = false;
}

function onClickOutsideMenus(e) {
    if (projectMenuRef.value && !projectMenuRef.value.contains(e.target)) {
        projectMenuOpen.value = false;
    }
    if (userMenuRef.value && !userMenuRef.value.contains(e.target)) {
        userMenuOpen.value = false;
    }
}

function onLogoutClick() {
    stateManagement.logout();
}

// Live Mode runs the published content, so it's only offered once the project has a published version.
const canSelectLiveMode = computed(() => !!state.value.selectedProject?.latestVersion);

// The global Live/Draft mode toggle. Switching modes clears all open tabs (same as switching
// project or delegate user, below) since a tab's running test session is tied to whichever
// execution path (published vs. draft) was active when it started, and refreshes the Dialogue
// Browser so it lists the right set of dialogues for the new mode.
function selectMode(mode) {
    if (state.value.mode === mode) return;
    if (mode === DLB_APP_MODE_LIVE && !canSelectLiveMode.value) return;
    state.value.mode = mode;
    dialogueWorkspace.value?.clearAllTabs();
    // Simulating or acting as someone is a choice made in one mode, never carried into the other.
    if (state.value.delegate) applyDelegate(null);
    dialogueBrowser.value?.listDialogues();
    // The "Test dialogues in:" selector offers draft languages in Authoring Mode and published
    // languages in Live Mode — refresh it so switching modes doesn't leave it showing the other
    // mode's list.
    dialogueWorkspace.value?.loadAvailableLanguages();
}

function onSwitchProjectClick() {
    closeProjectMenu();
    dialogueWorkspace.value?.clearAllTabs();
    state.value.selectedProject = null;
}

const showConfigureProject = ref(false);
const isAdmin = computed(() => !!state.value.user?.roles?.includes('admin'));

const canConfigureProject = computed(() =>
    isAdmin.value && state.value.mode === DLB_APP_MODE_DRAFT);
const configureProjectDisabledReason = computed(() => {
    if (!isAdmin.value) return "You don't have permission to configure projects.";
    if (state.value.mode !== DLB_APP_MODE_DRAFT) return 'Switch to Authoring Mode to configure the project.';
    return '';
});

function onConfigureProjectClick() {
    if (!canConfigureProject.value) return;
    closeProjectMenu();
    showConfigureProject.value = true;
}

function onProjectConfigured(updated) {
    showConfigureProject.value = false;
    state.value.selectedProject = { ...state.value.selectedProject, slug: updated.slug };
    // The modal only reports the slug and draft name — re-fetch for the name to show (the
    // published one, as on mount) and to recompute the unpublished-changes state.
    authoringClient.getProject(updated.slug)
        .then((project) => {
            state.value.selectedProject = {
                ...state.value.selectedProject,
                displayName: project.latestVersion?.displayName ?? project.draftDisplayName ?? project.slug,
            };
            refreshProjectMetadataChanged(project);
        })
        .catch(() => { /* leave the previous unpublished-changes state as-is */ });
    // Configure Project may have added/removed a translation language — refresh the "Test
    // dialogues in:" selector so it reflects the latest list without needing a page reload.
    dialogueWorkspace.value?.loadAvailableLanguages();
    // Renaming a speaker (#398) changed nodes and translations across the project: the dialogues
    // are now marked changed, and every open tab may show stale content.
    if (updated.renamedSpeakers) {
        dialogueBrowser.value?.listDialogues();
        dialogueWorkspace.value?.speakersRenamed();
    }
}

// Whether the currently selected project's draft metadata (display name, description, label,
// translation-language registry or speakers) differs from what's currently published — seeded on
// mount (see onMounted above) and refreshed after every Configure Project save. The same moments
// load the project's draft speakers for the node editor (#396).
const projectMetadataChanged = ref(false);

function refreshProjectMetadataChanged(project) {
    setProjectSpeakers(project.draftSpeakers);
    projectMetadataChanged.value = project.draftDisplayName !== (project.latestVersion?.displayName ?? null)
        || project.draftDescription !== (project.latestVersion?.description ?? null)
        || project.draftLabel !== (project.latestVersion?.label ?? null)
        || (project.draftTranslationLanguages ?? []).some((l) => l.isNew || l.isDeleted)
        || speakersDiffer(project.draftSpeakers, project.latestVersion?.speakers);
}

// Whether the currently selected project has any dialogue that's new, changed, or pending
// deletion — reported by DialogueBrowser (which already fetches this list) whenever it
// (re)loads its tree.
const hasUnpublishedDialogueChanges = ref(false);
const hasUnpublishedChanges = computed(() =>
    hasUnpublishedDialogueChanges.value || projectMetadataChanged.value);
const canPublish = computed(() =>
    isAdmin.value && hasUnpublishedChanges.value && state.value.mode === DLB_APP_MODE_DRAFT);
const publishDisabledReason = computed(() => {
    if (!isAdmin.value) return "You don't have permission to publish projects.";
    if (state.value.mode !== DLB_APP_MODE_DRAFT) return 'Switch to Authoring Mode to publish.';
    if (!hasUnpublishedChanges.value) return 'There are no unpublished changes to publish.';
    return '';
});

const showPublishWizard = ref(false);

// ---- Discard All Draft Changes (#364) ----
// The inverse of Publish: brings the whole draft back to the latest published version, so it has
// the same permission and needs a published version to go back to.

const canDiscardAll = computed(() => canPublish.value && !!state.value.selectedProject?.latestVersion);
const discardAllDisabledReason = computed(() => {
    if (!isAdmin.value) return "You don't have permission to discard the project's draft changes.";
    if (state.value.mode !== DLB_APP_MODE_DRAFT) return 'Switch to Authoring Mode to discard draft changes.';
    if (!state.value.selectedProject?.latestVersion) {
        return "This project hasn't been published yet, so there are no published changes to go back to.";
    }
    if (!hasUnpublishedChanges.value) return 'There are no draft changes to discard.';
    return '';
});

// { changed, added, deleted } dialogue counts while the confirmation is open, or null.
const discardAllPrompt = ref(null);
const discardingAll = ref(false);

function onDiscardAllClick() {
    if (!canDiscardAll.value) return;
    closeProjectMenu();
    authoringClient.listDraftDialogues(state.value.selectedProject.slug)
        .then((dialogues) => {
            discardAllPrompt.value = {
                changed: dialogues.filter((d) => !d.isNew && !d.isDeleted && d.isChanged).length,
                added: dialogues.filter((d) => d.isNew).length,
                deleted: dialogues.filter((d) => d.isDeleted && !d.isNew).length,
            };
        })
        .catch((error) => {
            showError(describeError(error));
        });
}

function confirmDiscardAll() {
    const slug = state.value.selectedProject.slug;
    discardingAll.value = true;
    authoringClient.discardAllDraftChanges(slug)
        .then(() => {
            discardAllPrompt.value = null;
            // Dialogues may have been removed or renamed back, so no open tab can be trusted.
            dialogueWorkspace.value?.clearAllTabs();
            dialogueBrowser.value?.listDialogues();
            dialogueWorkspace.value?.loadAvailableLanguages();
            return authoringClient.getProject(slug).then((project) => refreshProjectMetadataChanged(project));
        })
        .catch((error) => {
            showError(describeError(error));
        })
        .finally(() => {
            discardingAll.value = false;
        });
}

function onPublishProjectClick() {
    if (!canPublish.value) return;
    closeProjectMenu();
    showPublishWizard.value = true;
}

// Export downloads the project's *published* content — deliberately available only in Live Mode
// (unlike Configure/Publish, which are Authoring-Mode-only) since it's a snapshot of what's
// actually live, not the in-progress draft.
const exporting = ref(false);
const canExportProject = computed(() =>
    isAdmin.value && state.value.mode === DLB_APP_MODE_LIVE
    && !!state.value.selectedProject?.latestVersion);
const exportProjectDisabledReason = computed(() => {
    if (!isAdmin.value) return "You don't have permission to export projects.";
    if (state.value.mode !== DLB_APP_MODE_LIVE) return 'Switch to Live Mode to export the project.';
    if (!state.value.selectedProject?.latestVersion) return 'This project has not been published yet.';
    return '';
});

function onExportProjectClick() {
    if (!canExportProject.value || exporting.value) return;
    closeProjectMenu();
    const slug = state.value.selectedProject.slug;
    exporting.value = true;
    authoringClient.exportProject(slug)
        .then((blob) => downloadBlob(blob, slug + '.zip'))
        .catch((error) => {
            showError(describeError(error));
        })
        .finally(() => {
            exporting.value = false;
        });
}

function onProjectPublished(version) {
    showPublishWizard.value = false;
    if (state.value.selectedProject) {
        state.value.selectedProject = { ...state.value.selectedProject, latestVersion: version ?? state.value.selectedProject.latestVersion };
    }
    // A successful publish reconciles metadata/language changes too — not just dialogue content.
    projectMetadataChanged.value = false;
    // Refresh the tree so newly-published dialogues show their "Published" badge.
    dialogueBrowser.value?.listDialogues();
}

// ---- Importing scripts (#339) and translations (#340) ----
// Both import into the draft content, so like Configure/Publish they're Authoring-Mode-only; any
// author may import (DIALOGUE_AUTHOR), not only an admin.

const isAuthor = computed(() => isAdmin.value || !!state.value.user?.roles?.includes('editor'));
const canImport = computed(() => isAuthor.value && state.value.mode === DLB_APP_MODE_DRAFT);
const importDisabledReason = computed(() => {
    if (!isAuthor.value) return "You don't have permission to import into this project.";
    if (state.value.mode !== DLB_APP_MODE_DRAFT) return 'Switch to Authoring Mode to import.';
    return '';
});

// 'scripts' or 'translations' while that import modal is open.
const importKind = ref(null);
const importDialogues = ref([]);
const importLanguages = ref([]);

function onImportClick(kind) {
    if (!canImport.value) return;
    closeProjectMenu();
    const slug = state.value.selectedProject?.slug;
    // The modals preview against the current draft dialogues (and, for translations, the
    // project's translation languages), so fetch them fresh rather than relying on whatever the
    // Dialogue Browser last loaded.
    Promise.all([
        authoringClient.listDraftDialogues(slug),
        kind === 'translations' ? authoringClient.getProject(slug) : Promise.resolve(null),
    ])
        .then(([dialogues, project]) => {
            importDialogues.value = (dialogues ?? []).map((d) => ({
                name: d.name, isDeleted: d.isDeleted, translatedInto: d.translatedInto ?? [],
            }));
            importLanguages.value = (project?.draftTranslationLanguages ?? [])
                .filter((l) => !l.isDeleted)
                .map((l) => ({ code: l.translationLanguageCode, name: l.translationLanguageName }));
            importKind.value = kind;
        })
        .catch((error) => {
            showError(describeError(error));
        });
}

function onScriptsImported(results) {
    dialogueBrowser.value?.listDialogues();
    const replaced = results.filter((result) => result.replaced).map((result) => result.dialogueName);
    if (replaced.length) dialogueWorkspace.value?.dialoguesReplaced(replaced);
}

function onTranslationsImported(results) {
    dialogueBrowser.value?.listDialogues();
    dialogueWorkspace.value?.translationsReplaced(results.map((result) => result.dialogueName));
}

// A delegate is set on the shared clients, which outlive this page: clear it whenever a project
// is opened, so that one set in a previous project can't stay active unseen (#407).
setDelegateUser(null);
state.value.delegate = null;
const activeDelegateUser = computed(() => state.value.delegate?.label ?? null);
// Simulating a user (#411) runs dialogues against a copy of their variables, as test sessions
// (see DialogueWorkspace); acting as them ('act') does so for real.
const simulating = computed(() => state.value.delegate?.mode === 'simulate');
const showDelegateModal = ref(false);
// A pending change of the delegate, waiting for confirmation: { change: { mode, label }, apply }.
const delegateConfirm = ref(null);

function onSetDelegateUserClick() {
    closeUserMenu();
    showDelegateModal.value = true;
}

// Sets (or, with null, clears) the user being acted for, on the clients and in the page state.
function applyDelegate(delegate) {
    setDelegateUser(delegate?.subject ?? null);
    state.value.delegate = delegate;
    variableBrowser.value?.loadVariables();
}

// payload: { subject, label, mode } — subject is sent to the API, label is what we show, mode is
// 'simulate' or 'act'.
function onDelegateApply(payload) {
    showDelegateModal.value = false;
    const subject = payload?.subject || null;
    if (!subject) return;
    const delegate = { subject, label: payload.label || subject, mode: payload.mode };
    delegateConfirm.value = { change: { mode: delegate.mode, label: delegate.label }, apply: () => applyDelegate(delegate) };
}

function onDelegateClear() {
    showDelegateModal.value = false;
    delegateConfirm.value = { change: { mode: null, label: activeDelegateUser.value }, apply: () => applyDelegate(null) };
}

// Stopping, from the banner, needs no confirmation: the user is choosing to change nothing more.
function stopDelegate() {
    dialogueWorkspace.value?.clearAllTabs();
    applyDelegate(null);
}

function confirmDelegateChange() {
    dialogueWorkspace.value?.clearAllTabs();
    delegateConfirm.value?.apply();
    delegateConfirm.value = null;
}

function onResumeDialogue(dialogueName, options) {
    panels.value.selectMobileTab(1);
    dialogueWorkspace.value.resumeDialogue(dialogueName, options);
}

function onOpenDialogue(dialogueName) {
    panels.value.selectMobileTab(1);
    // Which execution path (published vs. draft) to test against is now decided by the global
    // Live/Draft mode toggle, which DialogueWorkspace reads directly from state.
    dialogueWorkspace.value.openDialogue(dialogueName);
}

function onNewDialogueStep() {
    variableBrowser.value?.loadVariables();
    // A dialogue can set $dlb.userGender itself, for example from the user's answer (#454).
    dialogueWorkspace.value?.loadTestUserGender();
}

function onDialogueSaved() {
    dialogueBrowser.value?.listDialogues();
}

function onChangeVariable() {
    dialogueWorkspace.value.reloadStep();
    // The test values may include $dlb.userGender, which the workspace's "Test as" shows (#454).
    dialogueWorkspace.value.loadTestUserGender();
}

function onActivateTab(tabId) {
    panels.value.selectMobileTab(1);
    dialogueWorkspace.value.activateTab(tabId);
}

function onResizePanels() {
    dialogueWorkspace.value.resize();
}
</script>

<template>
    <div class="w-screen h-screen flex flex-col bg-background">
        <header class="relative flex items-stretch bg-orange-darker z-[100] shadow-[0_2px_4px_rgba(0,0,0,0.35)]">
            <a class="shrink-0 border-r border-orange-dark" href="/"><img class="box-content h-[60px] pl-4 pr-4 py-3" src="../../assets/img/dlb-logo-medium-bright.png"></a>

            <!-- Mode switch: two states side by side, so it doesn't read as one of the menus -->
            <div class="hidden sm:flex flex-col justify-center gap-1 px-4 border-r border-orange-dark">
                <span class="flex items-center gap-1 font-title text-[10px] text-orange-light uppercase tracking-wide">
                    <FontAwesomeIcon icon="fa-solid fa-sliders" class="text-[9px]" />
                    Mode
                </span>
                <div class="flex rounded-md border border-orange-light/60 overflow-hidden" role="radiogroup" aria-label="Mode">
                    <button
                        type="button"
                        role="radio"
                        :aria-checked="state.mode === DLB_APP_MODE_LIVE"
                        :class="['flex items-center gap-2 px-3 py-1.5 font-title text-sm transition-colors', state.mode === DLB_APP_MODE_LIVE ? 'bg-mode-live text-orange-darker font-bold cursor-default' : canSelectLiveMode ? 'text-orange-light hover:bg-orange-dark hover:text-white cursor-pointer' : 'text-orange-light/40 cursor-not-allowed']"
                        :disabled="!canSelectLiveMode"
                        :title="canSelectLiveMode ? 'Test published dialogues' : 'This project has not been published yet.'"
                        data-test="mode-live"
                        @click="selectMode(DLB_APP_MODE_LIVE)"
                    >
                        <FontAwesomeIcon icon="fa-solid fa-play" class="text-xs" />
                        Live
                    </button>
                    <button
                        type="button"
                        role="radio"
                        :aria-checked="state.mode === DLB_APP_MODE_DRAFT"
                        :class="['flex items-center gap-2 px-3 py-1.5 font-title text-sm transition-colors border-l border-orange-light/60', state.mode === DLB_APP_MODE_DRAFT ? 'bg-mode-authoring text-white font-bold cursor-default' : 'text-orange-light hover:bg-orange-dark hover:text-white cursor-pointer']"
                        title="Edit and test draft dialogues"
                        data-test="mode-authoring"
                        @click="selectMode(DLB_APP_MODE_DRAFT)"
                    >
                        <FontAwesomeIcon icon="fa-solid fa-pen" class="text-xs" />
                        Authoring
                    </button>
                </div>
            </div>

            <!-- Project dropdown -->
            <div ref="projectMenuRef" class="hidden sm:flex items-stretch relative border-r border-orange-dark">
                <button
                    type="button"
                    class="flex items-center gap-3 px-4 hover:bg-orange-dark cursor-pointer transition-colors"
                    @click="toggleProjectMenu"
                >
                    <div class="flex flex-col justify-center leading-tight text-left">
                        <span class="flex items-center gap-1 font-title text-[10px] text-orange-light uppercase tracking-wide">
                            <FontAwesomeIcon icon="fa-solid fa-folder" class="text-[9px]" />
                            Project
                        </span>
                        <span class="font-title text-sm font-bold text-white">{{ state.selectedProject?.displayName }}</span>
                        <span class="font-mono text-[10px] text-orange-light">{{ state.selectedProject?.slug }}<template v-if="state.selectedProject?.latestVersion"> (published version {{ state.selectedProject.latestVersion.versionNumber }})</template></span>
                    </div>
                    <FontAwesomeIcon :icon="projectMenuOpen ? 'fa-solid fa-caret-up' : 'fa-solid fa-caret-down'" class="text-orange-light text-xs" />
                </button>

            </div>

            <Teleport to="body">
                <div v-if="projectMenuOpen"
                    class="fixed z-[9999] min-w-[200px] bg-white shadow-lg border border-grey-light rounded-b overflow-hidden"
                    :style="{ top: projectMenuPos.top + 'px', left: projectMenuPos.left + 'px' }"
                >
                    <button
                        type="button"
                        :class="['flex items-center gap-3 w-full px-4 py-2.5 font-title text-sm transition-colors', canConfigureProject ? 'text-orange-darker hover:bg-grey-lighter cursor-pointer' : 'text-grey-light cursor-not-allowed']"
                        :disabled="!canConfigureProject"
                        :title="configureProjectDisabledReason"
                        @click="onConfigureProjectClick"
                    >
                        <FontAwesomeIcon icon="fa-solid fa-sliders" class="w-4" :class="canConfigureProject ? 'text-orange-medium' : 'text-grey-light'" />
                        Configure Project
                    </button>
                    <button
                        type="button"
                        :class="['flex items-center gap-3 w-full px-4 py-2.5 font-title text-sm transition-colors', canPublish ? 'text-orange-darker hover:bg-grey-lighter cursor-pointer' : 'text-grey-light cursor-not-allowed']"
                        :disabled="!canPublish"
                        :title="publishDisabledReason"
                        @click="onPublishProjectClick"
                    >
                        <FontAwesomeIcon icon="fa-solid fa-rocket" class="w-4" :class="canPublish ? 'text-orange-medium' : 'text-grey-light'" />
                        Publish Project
                    </button>
                    <button
                        type="button"
                        :class="['flex items-center gap-3 w-full px-4 py-2.5 font-title text-sm transition-colors', canDiscardAll ? 'text-orange-darker hover:bg-grey-lighter cursor-pointer' : 'text-grey-light cursor-not-allowed']"
                        :disabled="!canDiscardAll"
                        :title="discardAllDisabledReason"
                        data-test="menu-discard-all"
                        @click="onDiscardAllClick"
                    >
                        <FontAwesomeIcon icon="fa-solid fa-rotate-left" class="w-4" :class="canDiscardAll ? 'text-orange-medium' : 'text-grey-light'" />
                        Discard All Draft Changes…
                    </button>
                    <button
                        type="button"
                        :class="['flex items-center gap-3 w-full px-4 py-2.5 font-title text-sm transition-colors', (canExportProject && !exporting) ? 'text-orange-darker hover:bg-grey-lighter cursor-pointer' : 'text-grey-light cursor-not-allowed']"
                        :disabled="!canExportProject || exporting"
                        :title="exportProjectDisabledReason"
                        @click="onExportProjectClick"
                    >
                        <FontAwesomeIcon :icon="exporting ? 'fa-solid fa-circle-notch' : 'fa-solid fa-file-export'" :class="['w-4', canExportProject ? 'text-orange-medium' : 'text-grey-light', { 'animate-spin': exporting }]" />
                        Export Project
                    </button>
                    <div class="border-t border-grey-light mx-3"></div>
                    <button
                        type="button"
                        :class="['flex items-center gap-3 w-full px-4 py-2.5 font-title text-sm transition-colors', canImport ? 'text-orange-darker hover:bg-grey-lighter cursor-pointer' : 'text-grey-light cursor-not-allowed']"
                        :disabled="!canImport"
                        :title="importDisabledReason"
                        data-test="menu-import-scripts"
                        @click="onImportClick('scripts')"
                    >
                        <FontAwesomeIcon icon="fa-solid fa-file-import" class="w-4" :class="canImport ? 'text-orange-medium' : 'text-grey-light'" />
                        Import Scripts
                    </button>
                    <button
                        type="button"
                        :class="['flex items-center gap-3 w-full px-4 py-2.5 font-title text-sm transition-colors', canImport ? 'text-orange-darker hover:bg-grey-lighter cursor-pointer' : 'text-grey-light cursor-not-allowed']"
                        :disabled="!canImport"
                        :title="importDisabledReason"
                        data-test="menu-import-translations"
                        @click="onImportClick('translations')"
                    >
                        <FontAwesomeIcon icon="fa-solid fa-language" class="w-4" :class="canImport ? 'text-orange-medium' : 'text-grey-light'" />
                        Import Translations
                    </button>
                    <div class="border-t border-grey-light mx-3"></div>
                    <button type="button" class="flex items-center gap-3 w-full px-4 py-2.5 font-title text-sm text-orange-darker hover:bg-grey-lighter cursor-pointer transition-colors" @click="onSwitchProjectClick">
                        <FontAwesomeIcon icon="fa-solid fa-folder-minus" class="w-4 text-orange-medium" />
                        Close Project
                    </button>
                </div>
            </Teleport>

            <!-- User dropdown -->
            <div ref="userMenuRef" class="hidden sm:flex items-stretch relative border-r border-orange-dark">
                <button
                    type="button"
                    class="flex items-center gap-3 px-4 hover:bg-orange-dark cursor-pointer transition-colors"
                    @click="toggleUserMenu"
                >
                    <div class="flex flex-col justify-center leading-tight text-left">
                        <span class="flex items-center gap-1 font-title text-[10px] text-orange-light uppercase tracking-wide">
                            <FontAwesomeIcon icon="fa-solid fa-user" class="text-[9px]" />
                            User
                        </span>
                        <span class="font-title text-sm font-bold text-white">
                            {{ state.user?.name }}
                            <span v-if="activeDelegateUser" class="font-normal text-orange-light text-xs"> → {{ activeDelegateUser }}<template v-if="simulating"> (simulating)</template><template v-else> (acting)</template></span>
                        </span>
                        <span class="font-mono text-[10px] text-orange-light">{{ Array.isArray(state.user?.roles) ? state.user.roles.join(', ') : state.user?.roles }}</span>
                    </div>
                    <FontAwesomeIcon :icon="userMenuOpen ? 'fa-solid fa-caret-up' : 'fa-solid fa-caret-down'" class="text-orange-light text-xs" />
                </button>
            </div>

            <Teleport to="body">
                <div v-if="userMenuOpen"
                    class="fixed z-[9999] min-w-[200px] bg-white shadow-lg border border-grey-light rounded-b overflow-hidden"
                    :style="{ top: userMenuPos.top + 'px', left: userMenuPos.left + 'px' }"
                >
                    <button v-if="isAdmin" type="button" data-test="set-delegate-user" class="flex items-center gap-3 w-full px-4 py-2.5 font-title text-sm text-orange-darker hover:bg-grey-lighter cursor-pointer transition-colors" @click="onSetDelegateUserClick">
                        <FontAwesomeIcon icon="fa-solid fa-user-gear" class="w-4 text-orange-medium" />
                        Set Delegate User
                        <span v-if="activeDelegateUser" class="ml-auto text-xs font-mono text-orange-darker bg-orange-light/30 px-1.5 py-0.5 rounded">{{ activeDelegateUser }}</span>
                    </button>
                    <div v-if="isAdmin" class="border-t border-grey-light mx-3"></div>
                    <button type="button" class="flex items-center gap-3 w-full px-4 py-2.5 font-title text-sm text-orange-darker hover:bg-grey-lighter cursor-pointer transition-colors" @click="onLogoutClick">
                        <FontAwesomeIcon icon="fa-solid fa-right-from-bracket" class="w-4 text-orange-medium" />
                        Log out
                    </button>
                </div>
            </Teleport>

            <div class="hidden sm:flex self-stretch">
                <HeaderMenuItem text="Documentation" icon="fa-solid fa-arrow-up-right-from-square" link="https://www.dialoguebranch.com/docs/" />
            </div>
            <div class="grow"></div>
        </header>
        <ModeBar class="mb-2" :mode="state.mode" :delegate="state.delegate" @stop="stopDelegate" />

        <DelegateConfirmModal
            v-if="delegateConfirm"
            :change="delegateConfirm.change"
            @confirm="confirmDelegateChange"
            @cancel="delegateConfirm = null"
        />

        <Teleport to="body">
            <div v-if="discardAllPrompt" class="fixed inset-0 z-[10000] flex items-center justify-center bg-black/50" data-test="discard-all-prompt">
                <div class="bg-white rounded-xl shadow-2xl w-full max-w-md mx-4 flex flex-col">
                    <div class="flex items-center gap-2 px-5 py-4 bg-orange-darker rounded-t-xl text-white font-title font-bold">
                        <FontAwesomeIcon icon="fa-solid fa-rotate-left" />
                        Discard All Draft Changes
                    </div>
                    <div class="px-5 py-4 flex flex-col gap-3 text-sm font-title">
                        <p>
                            Discard every draft change in <span class="font-bold text-orange-darker">{{ state.selectedProject?.displayName }}</span>?
                            The whole draft becomes identical to its published version (v{{ state.selectedProject?.latestVersion?.versionNumber }}) again:
                        </p>
                        <ul class="list-disc ml-5 text-xs">
                            <li>{{ discardAllPrompt.changed }} changed dialogue(s) go back to their published content and name;</li>
                            <li>{{ discardAllPrompt.added }} new dialogue(s) are removed;</li>
                            <li>{{ discardAllPrompt.deleted }} dialogue(s) pending deletion are restored;</li>
                            <li>the project's name, description and translation languages go back to the published ones.</li>
                        </ul>
                        <div class="flex items-start gap-2 border border-orange-medium/40 bg-orange-light/10 text-orange-darker rounded-lg px-3 py-2.5 text-xs">
                            <FontAwesomeIcon icon="fa-solid fa-circle-exclamation" class="shrink-0 mt-0.5" />
                            <span>This can't be undone, and it discards everyone's draft changes in this project. Open tabs are closed.</span>
                        </div>
                    </div>
                    <div class="flex items-center justify-end gap-3 px-5 py-4 border-t border-grey-light bg-grey-lighter rounded-b-xl">
                        <button type="button" class="px-3 py-2 rounded font-title text-sm text-grey-dark border border-grey-light hover:bg-grey-light cursor-pointer" :disabled="discardingAll" @click="discardAllPrompt = null">Cancel</button>
                        <button
                            type="button"
                            class="px-3 py-2 rounded font-title text-sm text-white bg-orange-darker hover:bg-orange-dark cursor-pointer disabled:opacity-40"
                            :disabled="discardingAll"
                            data-test="discard-all-confirm"
                            @click="confirmDiscardAll"
                        >{{ discardingAll ? 'Discarding…' : 'Discard all changes' }}</button>
                    </div>
                </div>
            </div>
        </Teleport>

        <PublishProjectWizardModal
            v-if="showPublishWizard"
            :projectSlug="state.selectedProject?.slug"
            :projectDisplayName="state.selectedProject?.displayName ?? state.selectedProject?.slug"
            @close="showPublishWizard = false"
            @published="onProjectPublished"
        />

        <ImportScriptsModal
            v-if="importKind === 'scripts'"
            :dialogues="importDialogues"
            @close="importKind = null"
            @imported="onScriptsImported"
        />
        <ImportTranslationsModal
            v-if="importKind === 'translations'"
            :dialogues="importDialogues"
            :languages="importLanguages"
            @close="importKind = null"
            @imported="onTranslationsImported"
        />

        <ResizablePanels
            ref="panels"
            class="grow"
            cookiePrefix="mainPage"
            :mobileTabNames="['Dialogues', 'Interactions', 'Variables']"
            leftPanelLabel="Dialogues"
            rightPanelLabel="Variables"
            @resize="onResizePanels()"
        >
            <template #left>
                <DialogueBrowser
                    ref="dialogue-browser"
                    class="grow"
                    :openTabs="dialogueWorkspace?.tabs ?? []"
                    @resumeDialogue="onResumeDialogue"
                    @activateTab="onActivateTab"
                    @hasUnpublishedChanges="hasUnpublishedDialogueChanges = $event"
                    @openDialogue="onOpenDialogue"
                    @dialoguesReplaced="(names) => dialogueWorkspace?.dialoguesReplaced(names)"
                    @dialogueDeleted="(name) => dialogueWorkspace?.dialogueDeleted(name)"
                    @collapse="panels?.collapsePanel('left')"
                />
            </template>
            <template #main>
                <DialogueWorkspace ref="dialogue-workspace" class="grow" @newDialogueStep="onNewDialogueStep" @dialogueSaved="onDialogueSaved" @testVariablesChanged="variableBrowser?.loadVariables()" />
            </template>
            <template #right>
                <VariableBrowser ref="variable-browser" class="grow" @changeVariable="onChangeVariable" @collapse="panels?.collapsePanel('right')" />
            </template>
        </ResizablePanels>

        <ConfigureProjectModal
            v-if="showConfigureProject"
            :projectSlug="state.selectedProject?.slug"
            @close="showConfigureProject = false"
            @saved="onProjectConfigured"
        />

        <SetDelegateUserModal
            v-if="showDelegateModal"
            :currentDelegateUser="activeDelegateUser"
            @close="showDelegateModal = false"
            @apply="onDelegateApply"
            @clear="onDelegateClear"
        />

        <footer class="shrink-0 hidden sm:flex items-center gap-4 px-4 py-1 bg-grey-lighter border-t border-grey-light font-mono text-[11px] text-gray-400">
            <span>Logged in as <span class="text-gray-500 font-semibold">{{ state.user.name }}</span></span>
            <span class="text-grey-light">|</span>
            <span>Dialogue Branch Studio v{{ appVersion }}</span>
            <span class="text-grey-light">|</span>
            <span>{{ connectionInfo }}</span>
            <template v-if="evsStatusLabel">
                <span class="text-grey-light">|</span>
                <span data-test="evs-status" :title="evsStatusLabel.title">
                    <FontAwesomeIcon v-if="evsStatusLabel.unreachable" icon="fa-solid fa-triangle-exclamation" class="mr-1" />{{ evsStatusLabel.text }}
                </span>
            </template>
            <button
                v-if="isAdmin"
                class="flex items-center text-gray-400 hover:text-orange-darker cursor-pointer"
                title="Technical Information"
                @click="showTechnicalInfo = true"
            >
                <FontAwesomeIcon icon="fa-solid fa-circle-info" />
            </button>
        </footer>

        <TechnicalInfoModal
            v-if="showTechnicalInfo"
            @close="showTechnicalInfo = false"
        />
    </div>
</template>
