/*
 *
 *                 Copyright (c) 2023-2026 Fruit Tree Labs (www.fruittreelabs.com)
 *
 *
 *     This material is part of the Dialogue Branch Platform, and is covered by the MIT License
 *                                        as outlined below.
 *
 *                                            ----------
 *
 * Copyright (c) 2023-2026 Fruit Tree Labs (www.fruittreelabs.com)
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy of this software and
 * associated documentation files (the "Software"), to deal in the Software without restriction,
 * including without limitation the rights to use, copy, modify, merge, publish, distribute,
 * sublicense, and/or sell copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all copies or
 * substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED, INCLUDING BUT
 * NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND
 * NONINFRINGEMENT. IN NO EVENT SHALL THE AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM,
 * DAMAGES OR OTHER LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.
 */

package com.dialoguebranch.web.service.controller;

import com.dialoguebranch.web.service.Application;
import com.dialoguebranch.web.service.QueryRunner;
import com.dialoguebranch.web.service.auth.Permission;
import com.dialoguebranch.web.service.controller.schema.DeletedProjectSummary;
import com.dialoguebranch.web.service.controller.schema.authoring.*;
import com.dialoguebranch.web.service.controller.schema.authoring.DiscardedProjectChanges;
import com.dialoguebranch.web.service.exception.BadRequestException;
import com.dialoguebranch.web.service.exception.ConflictException;
import com.dialoguebranch.web.service.exception.HttpException;
import com.dialoguebranch.web.service.exception.NotFoundException;
import com.dialoguebranch.web.service.project.DraftDialogueService;
import com.dialoguebranch.web.service.project.DraftDiscardService;
import com.dialoguebranch.web.service.project.DraftProjectService;
import com.dialoguebranch.web.service.project.ProjectExportService;
import com.dialoguebranch.web.service.project.ProjectImportService;
import com.dialoguebranch.web.service.project.ProjectService;
import com.dialoguebranch.web.service.storage.model.DBDraftTranslationLanguage;
import com.dialoguebranch.web.service.storage.model.DBProject;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.UUID;

/**
 * Controller for the {@code /project/...} end-points of the Dialogue Branch Web Service. These
 * end-points allow authorised users (with the {@code editor} or {@code admin} role) to manage
 * project entities themselves — their metadata and language mappings — as opposed to the draft
 * dialogue content within a project, which is handled by {@link AuthoringController}.
 *
 * <p>Following the convention used throughout the rest of this API, every end-point is a short,
 * fixed action name (e.g. {@code /create-project}) that takes its parameters as query parameters
 * rather than as path variables, and only {@code GET} and {@code POST} are used.</p>
 *
 * @author Harm op den Akker
 */
@RestController
@SecurityRequirement(name = "bearerAuth")
@SecurityRequirement(name = "oauth2")
@RequestMapping(value = {"/v{version}/project", "/project"})
@Tag(name = "6. Projects", description = "End-points for managing projects and their language " +
		"mappings.")
public class ProjectController {

	@Autowired
	Application application;

	private final ProjectService projectService;
	private final DraftProjectService draftProjectService;
	private final DraftDialogueService draftDialogueService;
	private final ProjectExportService projectExportService;
	private final DraftDiscardService draftDiscardService;
	private final ProjectImportService projectImportService;

	private static final Logger logger = LoggerFactory.getLogger(ProjectController.class);

	/**
	 * Instances of this class are constructed through Spring.
	 *
	 * @param projectService       service used to look up, create, and delete {@link DBProject}s.
	 * @param draftProjectService  service used to read and edit a project's draft metadata
	 *                             (display name, description) and draft translation languages —
	 *                             the working copy edited in Authoring Mode, only taking effect
	 *                             once published (see {@link PublishController}).
	 * @param draftDialogueService service used to check which draft dialogues currently have
	 *                             content in a translation language, before it's removed.
	 * @param projectExportService service used to build a project's published-content export
	 *                             archive.
	 * @param projectImportService service used to create a new project from an uploaded export
	 *                             archive.
	 * @param draftDiscardService  service used to discard all of a project's draft changes.
	 */
	public ProjectController(ProjectService projectService, DraftProjectService draftProjectService,
			DraftDialogueService draftDialogueService, ProjectExportService projectExportService,
			ProjectImportService projectImportService, DraftDiscardService draftDiscardService) {
		this.projectService = projectService;
		this.draftProjectService = draftProjectService;
		this.draftDialogueService = draftDialogueService;
		this.projectExportService = projectExportService;
		this.projectImportService = projectImportService;
		this.draftDiscardService = draftDiscardService;
	}

	// ---------------------------------------------------------------- //
	// -------------------- Project Management -------------------- //
	// ---------------------------------------------------------------- //

	/**
	 * Lists all projects.
	 *
	 * @param request the HTTP request (to retrieve authentication headers).
	 * @param response the HTTP response (to add header WWW-Authenticate in case of a 401
	 *                 Unauthorized error).
	 * @param version the API version to use, e.g. '1'.
	 * @return the list of all projects.
	 * @throws HttpException if the user is not authorized.
	 */
	@Operation(summary = "List all projects.")
	@Parameter(name = "version", hidden = true)
	@GetMapping("/list-projects")
	public List<DBProject> listProjects(
			HttpServletRequest request,
			HttpServletResponse response,
			@Parameter(hidden = true) @PathVariable(value = "version") String version
	) throws HttpException {
		return QueryRunner.runQuery(
				(protocolVersion, user) -> {
					logger.info("GET /v{}/project/list-projects [user: {}]", version, user);
					return projectService.listProjects();
				},
				version, response, "", Permission.PROJECT_READ);
	}

	/**
	 * Gets a single project by its slug.
	 *
	 * @param request the HTTP request (to retrieve authentication headers).
	 * @param response the HTTP response (to add header WWW-Authenticate in case of a 401
	 *                 Unauthorized error).
	 * @param version the API version to use, e.g. '1'.
	 * @param projectSlug the unique slug of the project to retrieve.
	 * @return the matching project.
	 * @throws HttpException if the project does not exist or the user is not authorized.
	 */
	@Operation(summary = "Get a single project by slug.")
	@Parameter(name = "version", hidden = true)
	@GetMapping("/get-project")
	public DBProject getProject(
			HttpServletRequest request,
			HttpServletResponse response,
			@Parameter(hidden = true) @PathVariable(value = "version") String version,
			@RequestParam(value = "projectSlug") String projectSlug
	) throws HttpException {
		return QueryRunner.runQuery(
				(protocolVersion, user) -> {
					logger.info("GET /v{}/project/get-project [user: {}]", version, user);
					return projectService.findBySlug(projectSlug)
							.orElseThrow(() -> new NotFoundException(
									"Project not found: " + projectSlug));
				},
				version, response, "", Permission.PROJECT_READ);
	}

	/**
	 * Creates a new project with the given slug, display name, description, label, and source
	 * language, along with a starter draft dialogue to get the project off the ground.
	 *
	 * @param request the HTTP request (to retrieve authentication headers).
	 * @param response the HTTP response (to add header WWW-Authenticate in case of a 401
	 *                 Unauthorized error).
	 * @param version the API version to use, e.g. '1'.
	 * @param payload the new project's slug, display name, description, label, and source
	 *                language.
	 * @return the newly created project.
	 * @throws HttpException if required fields are missing, a project with the given slug
	 * already exists, or the user is not authorized.
	 */
	@Operation(summary = "Create a new project.")
	@Parameter(name = "version", hidden = true)
	@PostMapping("/create-project")
	@ResponseStatus(HttpStatus.CREATED)
	public DBProject createProject(
			HttpServletRequest request,
			HttpServletResponse response,
			@Parameter(hidden = true) @PathVariable(value = "version") String version,
			@RequestBody CreateProjectPayload payload
	) throws HttpException {
		return QueryRunner.runQuery(
				(protocolVersion, user) -> {
					logger.info("POST /v{}/project/create-project [user: {}]", version, user);
					if (payload.getSlug() == null || payload.getSlug().isBlank())
						throw new BadRequestException("Field 'slug' is required.");
					if (payload.getSourceLanguageCode() == null || payload.getSourceLanguageCode().isBlank())
						throw new BadRequestException("Field 'sourceLanguageCode' is required.");
					if (payload.getSourceLanguageName() == null || payload.getSourceLanguageName().isBlank())
						throw new BadRequestException("Field 'sourceLanguageName' is required.");
					if (projectService.findBySlug(payload.getSlug()).isPresent())
						throw new ConflictException(
								"A project with slug '" + payload.getSlug() + "' already exists.");
					return projectService.createProjectWithStarterDialogue(payload.getSlug(),
							payload.getDisplayName(), payload.getDescription(), payload.getLabel(),
							payload.getSourceLanguageCode(), payload.getSourceLanguageName());
				},
				version, response, "", Permission.PROJECT_CREATE);
	}

	/**
	 * Updates a project's draft display name, description and label. This is the working copy
	 * edited in Authoring Mode — it does not affect the project's published display
	 * name/description/label until the project is next published (see {@link PublishController}).
	 *
	 * @param request the HTTP request (to retrieve authentication headers).
	 * @param response the HTTP response (to add header WWW-Authenticate in case of a 401
	 *                 Unauthorized error).
	 * @param version the API version to use, e.g. '1'.
	 * @param projectSlug the unique slug of the project to update.
	 * @param payload the new draft display name, description and label for the project.
	 * @return the updated project.
	 * @throws HttpException if the project does not exist or the user is not authorized.
	 */
	@Operation(summary = "Update a project's draft display name, description and label.")
	@Parameter(name = "version", hidden = true)
	@PostMapping("/update-project")
	public DBProject updateProject(
			HttpServletRequest request,
			HttpServletResponse response,
			@Parameter(hidden = true) @PathVariable(value = "version") String version,
			@RequestParam(value = "projectSlug") String projectSlug,
			@RequestBody UpdateProjectPayload payload
	) throws HttpException {
		return QueryRunner.runQuery(
				(protocolVersion, user) -> {
					logger.info("POST /v{}/project/update-project [user: {}]", version, user);
					DBProject project = projectService.findBySlug(projectSlug)
							.orElseThrow(() -> new NotFoundException(
									"Project not found: " + projectSlug));
					return draftProjectService.updateDraftMetadata(project,
							payload.getDisplayName(), payload.getDescription(),
							payload.getLabel());
				},
				version, response, "", Permission.PROJECT_UPDATE);
	}

	/**
	 * Discards all of a project's draft changes (#364): its draft becomes identical to its latest
	 * published version again (display name and description, translation languages, and every
	 * dialogue; dialogues that were never published are removed). Needs the permission to publish,
	 * since it is its inverse. See {@link DraftDiscardService#discardAllChanges}.
	 *
	 * @param request the HTTP request (to retrieve authentication headers).
	 * @param response the HTTP response (to add header WWW-Authenticate in case of a 401
	 *                 Unauthorized error).
	 * @param version the API version to use, e.g. '1'.
	 * @param projectSlug the unique slug of the project.
	 * @return how many dialogues were reverted and removed.
	 * @throws HttpException if the project does not exist or was never published, or the user is
	 * not authorized.
	 */
	@Operation(summary = "Discard all of a project's draft changes, back to its published version.")
	@Parameter(name = "version", hidden = true)
	@PostMapping("/discard-draft-changes")
	public DiscardedProjectChanges discardDraftChanges(
			HttpServletRequest request,
			HttpServletResponse response,
			@Parameter(hidden = true) @PathVariable(value = "version") String version,
			@RequestParam(value = "projectSlug") String projectSlug
	) throws HttpException {
		return QueryRunner.runQuery(
				(protocolVersion, user) -> {
					logger.info("POST /v{}/project/discard-draft-changes [user: {}]", version,
							user);
					DBProject project = projectService.findBySlug(projectSlug)
							.orElseThrow(() -> new NotFoundException(
									"Project not found: " + projectSlug));
					return draftDiscardService.discardAllChanges(project);
				},
				version, response, "", Permission.PUBLISH_CREATE);
	}

	/**
	 * Lists the deleted projects (#403): projects whose dialogues were deleted but whose users'
	 * data was kept, with how much of it they still have. Most recently deleted first.
	 *
	 * @param request the HTTP request (to retrieve authentication headers).
	 * @param response the HTTP response (to add header WWW-Authenticate in case of a 401
	 *                 Unauthorized error).
	 * @param version the API version to use, e.g. '1'.
	 * @return the deleted projects.
	 * @throws HttpException if the user is not authorized.
	 */
	@Operation(summary = "List deleted projects whose users' data was kept.")
	@Parameter(name = "version", hidden = true)
	@GetMapping("/list-deleted-projects")
	public List<DeletedProjectSummary> listDeletedProjects(
			HttpServletRequest request,
			HttpServletResponse response,
			@Parameter(hidden = true) @PathVariable(value = "version") String version
	) throws HttpException {
		return QueryRunner.runQuery(
				(protocolVersion, user) -> {
					logger.info("GET /v{}/project/list-deleted-projects [user: {}]", version, user);
					return projectService.listDeletedProjects();
				},
				version, response, "", Permission.PROJECT_DELETE);
	}

	/**
	 * Deletes a deleted project for good (#403): all its users' variables, variable history and
	 * dialogue logs, and the project itself. Can't be undone.
	 *
	 * @param request the HTTP request (to retrieve authentication headers).
	 * @param response the HTTP response (to add header WWW-Authenticate in case of a 401
	 *                 Unauthorized error).
	 * @param version the API version to use, e.g. '1'.
	 * @param projectSlug the deleted project's slug ({@code <slug>__deleted}).
	 * @throws HttpException if there is no deleted project with that slug, or the user is not
	 * authorized.
	 */
	@Operation(summary = "Delete a deleted project for good, with all its users' data.")
	@Parameter(name = "version", hidden = true)
	@PostMapping("/purge-deleted-project")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void purgeDeletedProject(
			HttpServletRequest request,
			HttpServletResponse response,
			@Parameter(hidden = true) @PathVariable(value = "version") String version,
			@RequestParam(value = "projectSlug") String projectSlug
	) throws HttpException {
		QueryRunner.runQuery(
				(protocolVersion, user) -> {
					logger.info("POST /v{}/project/purge-deleted-project [user: {}, project: {}]",
							version, user, projectSlug);
					DBProject project = projectService.findDeletedBySlug(projectSlug)
							.orElseThrow(() -> new NotFoundException(
									"Deleted project not found: " + projectSlug));
					projectService.purgeDeletedProject(project);
					return null;
				},
				version, response, "", Permission.PROJECT_DELETE);
	}

	/**
	 * Applies a whole "Save Draft" batch from the Configure Project window in one atomic request:
	 * the project's draft display name/description/label, translation languages to remove,
	 * translation languages to add, and existing translation languages to rename (name and/or
	 * code). The entire batch is validated up front; if any part of it is invalid, none of it is
	 * applied (see {@link DraftProjectService#updateDraft}).
	 *
	 * @param request the HTTP request (to retrieve authentication headers).
	 * @param response the HTTP response (to add header WWW-Authenticate in case of a 401
	 *                 Unauthorized error).
	 * @param version the API version to use, e.g. '1'.
	 * @param projectSlug the unique slug of the project to update.
	 * @param payload the batch of draft changes to apply.
	 * @return the updated project.
	 * @throws HttpException if the project does not exist, the batch is invalid (a translation
	 * language id doesn't resolve to one owned by this project, a name/code is missing, or two
	 * languages would end up sharing a code), or the user is not authorized.
	 */
	@Operation(summary = "Apply a batch of draft changes (metadata and/or translation languages) "
			+ "to a project in one atomic request.")
	@Parameter(name = "version", hidden = true)
	@PostMapping("/update-draft")
	public DBProject updateDraft(
			HttpServletRequest request,
			HttpServletResponse response,
			@Parameter(hidden = true) @PathVariable(value = "version") String version,
			@RequestParam(value = "projectSlug") String projectSlug,
			@RequestBody UpdateProjectDraftPayload payload
	) throws HttpException {
		return QueryRunner.runQuery(
				(protocolVersion, user) -> {
					logger.info("POST /v{}/project/update-draft [user: {}]", version, user);
					DBProject project = projectService.findBySlug(projectSlug)
							.orElseThrow(() -> new NotFoundException(
									"Project not found: " + projectSlug));
					return draftProjectService.updateDraft(project, payload.getDisplayName(),
							payload.getDescription(), payload.getLabel(),
							payload.getRemoveLanguageIds(), payload.getAddLanguages(),
							payload.getUpdateLanguages(), payload.getSpeakers());
				},
				version, response, "", Permission.PROJECT_UPDATE);
	}

	/**
	 * Deletes a project (#315): the definition of its dialogues (draft and published dialogues,
	 * translations, and translation languages), which can't be undone. Its users' variables,
	 * variable history and dialogue logs are kept unless asked otherwise: the project then stays,
	 * marked as deleted, under the slug {@code <slug>__deleted} (its logs move along), so the
	 * original slug is free for a new project that can't inherit any of that data. With both
	 * {@code deleteVariables} and {@code deleteLogs}, it is removed for good. Either way it is
	 * unloaded from the running service. See {@link ProjectService#deleteProject}.
	 *
	 * @param request the HTTP request (to retrieve authentication headers).
	 * @param response the HTTP response (to add header WWW-Authenticate in case of a 401
	 *                 Unauthorized error).
	 * @param version the API version to use, e.g. '1'.
	 * @param projectSlug the unique slug of the project to delete.
	 * @param deleteVariables also delete all users' variables and variable history in the
	 *                        project.
	 * @param deleteLogs also delete all users' dialogue logs of the project.
	 * @throws HttpException if the project does not exist or the user is not authorized.
	 */
	@Operation(summary = "Delete a project's dialogues, optionally with its users' data.")
	@Parameter(name = "version", hidden = true)
	@PostMapping("/delete-project")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void deleteProject(
			HttpServletRequest request,
			HttpServletResponse response,
			@Parameter(hidden = true) @PathVariable(value = "version") String version,
			@RequestParam(value = "projectSlug") String projectSlug,
			@RequestParam(value = "deleteVariables", defaultValue = "false") boolean deleteVariables,
			@RequestParam(value = "deleteLogs", defaultValue = "false") boolean deleteLogs
	) throws HttpException {
		QueryRunner.runQuery(
				(protocolVersion, user) -> {
					logger.info("POST /v{}/project/delete-project [user: {}, deleteVariables: {}, "
							+ "deleteLogs: {}]", version, user, deleteVariables, deleteLogs);
					DBProject project = projectService.findBySlug(projectSlug)
							.orElseThrow(() -> new NotFoundException(
									"Project not found: " + projectSlug));
					projectService.deleteProject(project, deleteVariables, deleteLogs);
					application.getApplicationManager().unloadProject(projectSlug);
					return null;
				},
				version, response, "", Permission.PROJECT_DELETE);
	}

	// -------------------------------------------------------------- //
	// -------------------- Export / Import -------------------- //
	// -------------------------------------------------------------- //

	/**
	 * Exports a project's currently published content as a downloadable {@code .zip} archive, laid
	 * out so it can be fed straight back into {@code /import-project}. A project that has never been
	 * published has nothing to export.
	 *
	 * @param request the HTTP request (to retrieve authentication headers).
	 * @param response the HTTP response (to add header WWW-Authenticate in case of a 401
	 *                 Unauthorized error).
	 * @param version the API version to use, e.g. '1'.
	 * @param projectSlug the unique slug of the project to export.
	 * @return the archive as a binary response with a {@code Content-Disposition: attachment}
	 * header.
	 * @throws HttpException if the project does not exist, has never been published, or the user is
	 * not authorized.
	 */
	@Operation(summary = "Export a project's published content as a downloadable .zip archive.")
	@Parameter(name = "version", hidden = true)
	@GetMapping("/export-project")
	public ResponseEntity<byte[]> exportProject(
			HttpServletRequest request,
			HttpServletResponse response,
			@Parameter(hidden = true) @PathVariable(value = "version") String version,
			@RequestParam(value = "projectSlug") String projectSlug
	) throws HttpException {
		return QueryRunner.runQuery(
				(protocolVersion, user) -> {
					logger.info("GET /v{}/project/export-project [user: {}]", version, user);
					DBProject project = projectService.findBySlug(projectSlug)
							.orElseThrow(() -> new NotFoundException(
									"Project not found: " + projectSlug));
					byte[] archive = projectExportService.exportProject(project);
					return ResponseEntity.ok()
							.contentType(MediaType.valueOf("application/zip"))
							.header(HttpHeaders.CONTENT_DISPOSITION,
									"attachment; filename=\"" + project.getSlug() + ".zip\"")
							.body(archive);
				},
				version, response, "", Permission.PROJECT_IMPORT_EXPORT);
	}

	/**
	 * Imports a new project from a {@code .zip} archive previously produced by {@code
	 * /export-project}. The archive's {@code dlb-project.xml} determines the new project's slug; the
	 * import is rejected if a project with that slug already exists.
	 *
	 * @param request the HTTP request (to retrieve authentication headers).
	 * @param response the HTTP response (to add header WWW-Authenticate in case of a 401
	 *                 Unauthorized error).
	 * @param version the API version to use, e.g. '1'.
	 * @param file the uploaded {@code .zip} archive.
	 * @return the newly created project, already published as version 1.
	 * @throws HttpException if the archive is missing/invalid, a project with its slug already
	 * exists, or the user is not authorized.
	 */
	@Operation(summary = "Import a new project from a previously exported .zip archive.")
	@Parameter(name = "version", hidden = true)
	@PostMapping(value = "/import-project", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
	@ResponseStatus(HttpStatus.CREATED)
	public DBProject importProject(
			HttpServletRequest request,
			HttpServletResponse response,
			@Parameter(hidden = true) @PathVariable(value = "version") String version,
			@RequestParam(value = "file") MultipartFile file
	) throws HttpException {
		return QueryRunner.runQuery(
				(protocolVersion, user) -> {
					logger.info("POST /v{}/project/import-project [user: {}]", version, user);
					return projectImportService.importProject(file);
				},
				version, response, "", Permission.PROJECT_IMPORT_EXPORT);
	}

	// ------------------------------------------------------------------------ //
	// -------------------- Translation Language Management -------------------- //
	// ------------------------------------------------------------------------ //

	/**
	 * Resolves the draft translation language with the given {@code id}, checking that it belongs
	 * to {@code project}.
	 *
	 * @param project               the project the translation language must belong to.
	 * @param translationLanguageId the id of the draft translation language to resolve.
	 * @return the matching draft translation language.
	 * @throws NotFoundException if no such translation language exists, or it belongs to a
	 * different project.
	 */
	private DBDraftTranslationLanguage resolveOwnedDraftLanguage(DBProject project,
			UUID translationLanguageId) throws NotFoundException {
		return draftProjectService.findById(translationLanguageId)
				.filter(l -> l.getProject().getId().equals(project.getId()))
				.orElseThrow(() -> new NotFoundException(
						"Translation language not found: " + translationLanguageId));
	}

	/**
	 * Adds an additional draft translation language to a project, on top of its fixed source
	 * language. This does not affect the project's published translation languages until the
	 * project is next published (see {@link PublishController}).
	 *
	 * @param request the HTTP request (to retrieve authentication headers).
	 * @param response the HTTP response (to add header WWW-Authenticate in case of a 401
	 *                 Unauthorized error).
	 * @param version the API version to use, e.g. '1'.
	 * @param projectSlug the unique slug of the project to add the language to.
	 * @param payload the display name and language code of the translation language to add.
	 * @return the newly added draft translation language.
	 * @throws HttpException if the project does not exist, a (non-deleted) translation language
	 * with the same code already exists, or the user is not authorized.
	 */
	@Operation(summary = "Add a draft translation language to a project.")
	@Parameter(name = "version", hidden = true)
	@PostMapping("/add-translation-language")
	@ResponseStatus(HttpStatus.CREATED)
	public DBDraftTranslationLanguage addTranslationLanguage(
			HttpServletRequest request,
			HttpServletResponse response,
			@Parameter(hidden = true) @PathVariable(value = "version") String version,
			@RequestParam(value = "projectSlug") String projectSlug,
			@RequestBody AddTranslationLanguagePayload payload
	) throws HttpException {
		return QueryRunner.runQuery(
				(protocolVersion, user) -> {
					logger.info("POST /v{}/project/add-translation-language [user: {}]", version,
							user);
					DBProject project = projectService.findBySlug(projectSlug)
							.orElseThrow(() -> new NotFoundException(
									"Project not found: " + projectSlug));
					return draftProjectService.addDraftLanguage(project,
							payload.getTranslationLanguageName(), payload.getTranslationLanguageCode());
				},
				version, response, "", Permission.PROJECT_MANAGE_LANGUAGES);
	}

	/**
	 * Removes a draft translation language from a project. A soft delete — reversible until the
	 * project is next published, at which point the language (and any draft content still in it)
	 * is actually removed. Use {@code /find-language-references} first to warn about draft
	 * dialogues that currently have content in this language.
	 *
	 * @param request the HTTP request (to retrieve authentication headers).
	 * @param response the HTTP response (to add header WWW-Authenticate in case of a 401
	 *                 Unauthorized error).
	 * @param version the API version to use, e.g. '1'.
	 * @param projectSlug the unique slug of the project to remove the language from.
	 * @param translationLanguageId the id of the draft translation language to remove.
	 * @throws HttpException if the project or translation language does not exist, or the user is
	 * not authorized.
	 */
	@Operation(summary = "Remove a draft translation language from a project.")
	@Parameter(name = "version", hidden = true)
	@PostMapping("/remove-translation-language")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void removeTranslationLanguage(
			HttpServletRequest request,
			HttpServletResponse response,
			@Parameter(hidden = true) @PathVariable(value = "version") String version,
			@RequestParam(value = "projectSlug") String projectSlug,
			@RequestParam(value = "translationLanguageId") UUID translationLanguageId
	) throws HttpException {
		QueryRunner.runQuery(
				(protocolVersion, user) -> {
					logger.info("POST /v{}/project/remove-translation-language [user: {}]",
							version, user);
					DBProject project = projectService.findBySlug(projectSlug)
							.orElseThrow(() -> new NotFoundException(
									"Project not found: " + projectSlug));
					DBDraftTranslationLanguage language =
							resolveOwnedDraftLanguage(project, translationLanguageId);
					draftProjectService.removeDraftLanguage(language);
					return null;
				},
				version, response, "", Permission.PROJECT_MANAGE_LANGUAGES);
	}

	/**
	 * Reverts a pending deletion previously made via {@code /remove-translation-language}, marking
	 * the language as no longer pending deletion. Has no effect once the project has been
	 * published since the removal (at which point the draft row is gone for good).
	 *
	 * @param request the HTTP request (to retrieve authentication headers).
	 * @param response the HTTP response (to add header WWW-Authenticate in case of a 401
	 *                 Unauthorized error).
	 * @param version the API version to use, e.g. '1'.
	 * @param projectSlug the unique slug of the project to restore the language for.
	 * @param translationLanguageId the id of the draft translation language to restore.
	 * @throws HttpException if the project or translation language does not exist, or the user is
	 * not authorized.
	 */
	@Operation(summary = "Restore a draft translation language pending deletion.")
	@Parameter(name = "version", hidden = true)
	@PostMapping("/restore-translation-language")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void restoreTranslationLanguage(
			HttpServletRequest request,
			HttpServletResponse response,
			@Parameter(hidden = true) @PathVariable(value = "version") String version,
			@RequestParam(value = "projectSlug") String projectSlug,
			@RequestParam(value = "translationLanguageId") UUID translationLanguageId
	) throws HttpException {
		QueryRunner.runQuery(
				(protocolVersion, user) -> {
					logger.info("POST /v{}/project/restore-translation-language [user: {}]",
							version, user);
					DBProject project = projectService.findBySlug(projectSlug)
							.orElseThrow(() -> new NotFoundException(
									"Project not found: " + projectSlug));
					DBDraftTranslationLanguage language =
							resolveOwnedDraftLanguage(project, translationLanguageId);
					draftProjectService.restoreDraftLanguage(language);
					return null;
				},
				version, response, "", Permission.PROJECT_MANAGE_LANGUAGES);
	}

	/**
	 * Returns the names of every draft dialogue that currently has content in the given draft
	 * translation language — informational only, used to warn an author what removing the
	 * language would affect before they confirm it.
	 *
	 * @param request the HTTP request (to retrieve authentication headers).
	 * @param response the HTTP response (to add header WWW-Authenticate in case of a 401
	 *                 Unauthorized error).
	 * @param version the API version to use, e.g. '1'.
	 * @param projectSlug the unique slug of the project the language belongs to.
	 * @param translationLanguageId the id of the draft translation language to check.
	 * @return the sorted, distinct list of dialogue names with content in this language.
	 * @throws HttpException if the project or translation language does not exist, or the user is
	 * not authorized.
	 */
	@Operation(summary = "Find draft dialogues with content in a given draft translation language.")
	@Parameter(name = "version", hidden = true)
	@GetMapping("/find-language-references")
	public List<String> findLanguageReferences(
			HttpServletRequest request,
			HttpServletResponse response,
			@Parameter(hidden = true) @PathVariable(value = "version") String version,
			@RequestParam(value = "projectSlug") String projectSlug,
			@RequestParam(value = "translationLanguageId") UUID translationLanguageId
	) throws HttpException {
		return QueryRunner.runQuery(
				(protocolVersion, user) -> {
					logger.info("GET /v{}/project/find-language-references [user: {}]", version,
							user);
					DBProject project = projectService.findBySlug(projectSlug)
							.orElseThrow(() -> new NotFoundException(
									"Project not found: " + projectSlug));
					DBDraftTranslationLanguage language =
							resolveOwnedDraftLanguage(project, translationLanguageId);
					return draftDialogueService.findDialoguesUsingLanguage(language);
				},
				version, response, "", Permission.PROJECT_MANAGE_LANGUAGES);
	}

	/**
	 * Returns how much of a project's draft uses a speaker: the nodes whose speaker it is, the
	 * dialogues they are in, and the translations with a group for it — informational only, used
	 * to confirm a rename (#398) before it's saved with {@code /update-draft}.
	 *
	 * @param request the HTTP request (to retrieve authentication headers).
	 * @param response the HTTP response (to add header WWW-Authenticate in case of a 401
	 *                 Unauthorized error).
	 * @param version the API version to use, e.g. '1'.
	 * @param projectSlug the unique slug of the project.
	 * @param speaker the speaker's name.
	 * @return the counts.
	 * @throws HttpException if the project does not exist, or the user is not authorized.
	 */
	@Operation(summary = "Count the draft nodes, dialogues and translations that use a speaker.")
	@Parameter(name = "version", hidden = true)
	@GetMapping("/find-speaker-references")
	public DraftDialogueService.SpeakerReferences findSpeakerReferences(
			HttpServletRequest request,
			HttpServletResponse response,
			@Parameter(hidden = true) @PathVariable(value = "version") String version,
			@RequestParam(value = "projectSlug") String projectSlug,
			@RequestParam(value = "speaker") String speaker
	) throws HttpException {
		return QueryRunner.runQuery(
				(protocolVersion, user) -> {
					logger.info("GET /v{}/project/find-speaker-references [user: {}]", version,
							user);
					DBProject project = projectService.findBySlug(projectSlug)
							.orElseThrow(() -> new NotFoundException(
									"Project not found: " + projectSlug));
					return draftDialogueService.findSpeakerReferences(project, speaker);
				},
				version, response, "", Permission.PROJECT_UPDATE);
	}

}
