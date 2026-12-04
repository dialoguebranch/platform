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

package com.dialoguebranch.web.service.controller.schema.authoring;

/**
 * Request payload for updating a project's display name, description and label.
 *
 * @author Harm op den Akker
 */
public class UpdateProjectPayload {

	/** Creates a new, empty {@link UpdateProjectPayload}. */
	public UpdateProjectPayload() { }

	private String displayName;
	private String description;
	private String label;

	/**
	 * Returns the human-readable display name to update the project with.
	 *
	 * @return the human-readable display name to update the project with.
	 */
	public String getDisplayName() { return displayName; }

	/**
	 * Sets the human-readable display name to update the project with.
	 *
	 * @param displayName the human-readable display name to update the project with.
	 */
	public void setDisplayName(String displayName) { this.displayName = displayName; }

	/**
	 * Returns the description to update the project with.
	 *
	 * @return the description to update the project with.
	 */
	public String getDescription() { return description; }

	/**
	 * Sets the description to update the project with.
	 *
	 * @param description the description to update the project with.
	 */
	public void setDescription(String description) { this.description = description; }

	/**
	 * Returns the label to update the project with.
	 *
	 * @return the label to update the project with.
	 */
	public String getLabel() { return label; }

	/**
	 * Sets the label to update the project with.
	 *
	 * @param label the label to update the project with.
	 */
	public void setLabel(String label) { this.label = label; }
}
