package com.dialoguebranch.web.service.project;

import com.dialoguebranch.web.service.storage.model.DBDraftDialogue;
import com.dialoguebranch.web.service.storage.model.DBDraftTranslationLanguage;
import com.dialoguebranch.web.service.storage.model.DBProject;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests for {@link ProjectService}, in particular {@link ProjectService#deleteProject}, which
 * must permanently remove every draft dialogue row before the project row itself is deleted (a
 * regression once {@link DraftDialogueService#deleteDialogue} became a revertible soft-delete —
 * see {@link DraftDialogueService#hardDeleteDialogue}).
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class ProjectServiceTest {

	@Autowired
	private ProjectService projectService;

	@Autowired
	private DraftDialogueService draftDialogueService;

	@Autowired
	private DraftProjectService draftProjectService;

	@Autowired
	private PublishService publishService;

	@Test
	void deleteProjectRemovesDraftAndPublishedTranslationsBeforeTheirLanguageRegistryRowsWithoutForeignKeyViolation()
			throws Exception {
		DBProject project = projectService.createProject("delete-project-lang-test",
				"Delete Project Language Test", "", "en", "English");
		DBDraftDialogue dialogue = draftDialogueService.createDialogue(project, "basic");
		draftDialogueService.createNode(dialogue, "Start", "title: Start\nspeaker: Narrator", "Hello.");

		// A draft translation language, plus a translation row referencing it — this exercises the
		// new draft_translations -> draft_translation_languages foreign key.
		DBDraftTranslationLanguage language = draftProjectService.addDraftLanguage(project, "Dutch", "nl-NL");
		draftDialogueService.createOrUpdateTranslation(dialogue, language, "{}");

		// Publish so a published_translations row (referencing a version-scoped
		// published_translation_languages row) also exists, exercising that foreign key too.
		PublishService.PublishResult publishResult = publishService.publish(project, null);
		if (!publishResult.isSuccess()) {
			throw new AssertionError("Publish failed: " + publishResult.getErrors());
		}

		// Must not throw (e.g. a foreign key violation from deleting the language registry rows
		// while draft/published translation rows still reference them).
		projectService.deleteProject(project, false, false);

		assertTrue(projectService.findBySlug("delete-project-lang-test").isEmpty());
	}

	@Test
	void deleteProjectRemovesSoftDeletedDraftDialoguesTooWithoutForeignKeyViolation() {
		DBProject project = projectService.createProject("delete-project-test", "Delete Project Test", "", "en", "English");
		DBDraftDialogue kept = draftDialogueService.createDialogue(project, "kept");
		draftDialogueService.createNode(kept, "Start", "title: Start\nspeaker: Narrator", "");
		DBDraftDialogue pendingDeletion = draftDialogueService.createDialogue(project, "pending-deletion");
		draftDialogueService.createNode(pendingDeletion, "Start", "title: Start\nspeaker: Narrator", "");

		// Soft-delete one of the two — its row is deliberately left behind (revertible) rather
		// than removed, unlike the other, still-active dialogue.
		draftDialogueService.deleteDialogue(pendingDeletion);

		// Must not throw (e.g. a foreign key violation from draft dialogue rows still
		// referencing this project when the project row itself is deleted).
		projectService.deleteProject(project, false, false);

		assertTrue(draftDialogueService.listDialogues(project).isEmpty());
		assertTrue(projectService.findBySlug("delete-project-test").isEmpty());
	}

	/**
	 * Regression test for #298: {@code draft_description} is a {@code TEXT} column (see
	 * {@code V2__project_metadata_draft_publish.sql}), not capped at 255 characters — the entity
	 * mapping must say so too, or the test schema (generated from the entity, not Flyway) silently
	 * disagrees with every real deployment.
	 */
	@Test
	void draftDescriptionLongerThan255CharactersIsPersisted() {
		String longDescription = "x".repeat(300);
		DBProject project = projectService.createProject("long-description-test",
				"Long Description Test", longDescription, "en", "English");

		DBProject reloaded = projectService.findBySlug("long-description-test").orElseThrow();
		assertEquals(longDescription, reloaded.getDraftDescription());
	}

	@Test
	void aNewProjectsStarterDialogueSaysItWasGeneratedAutomatically() {
		DBProject project = projectService.createProjectWithStarterDialogue("starter-test",
				"Starter Test", "", "", "en", "English");

		DBDraftDialogue dialogue = draftDialogueService.findDialogue(project, "default")
				.orElseThrow();
		assertEquals("// This dialogue was generated automatically when the project was "
				+ "created, as a starting point.", dialogue.getPreamble());
		assertEquals(1, draftDialogueService.listNodes(dialogue).size());
	}

}
