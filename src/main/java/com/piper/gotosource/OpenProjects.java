package com.piper.gotosource;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.project.ProjectManager;
import com.intellij.psi.search.GlobalSearchScope;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * The set of projects one navigation may look into: every project currently open in this IDE
 * process, with the current project first.
 * <p>
 * "Open in this IDE process" is the definition of the workspace. It matches how the plugin is
 * used: one window per repository, several windows open at once, and a call site in one window
 * whose implementation lives in another. Deriving the scope from paths instead (a base path, its
 * parent folder, sibling folders) was tried and dropped — it either missed the case where the
 * related project sits elsewhere on disk, or dragged in unrelated projects that happened to share
 * a parent folder.
 * <p>
 * Nothing here is cached. {@link ProjectManager#getOpenProjects()} is the live list, so opening
 * or closing a window is reflected by the very next navigation. Open windows are collapsed
 * <em>before</em> use, because a window can be closed between the call and the search; every
 * consumer also guards against {@code AlreadyDisposedException}.
 */
final class OpenProjects {

    private OpenProjects() {
    }

    /**
     * Returns the projects to search, current project first, then the other open windows in the
     * order the platform reports them. Never null; empty only when nothing usable is open.
     */
    @NotNull
    static List<Project> inWorkspace(@Nullable Project current) {
        List<Project> projects = new ArrayList<Project>();
        if (current != null && !isUsable(current)) {
            current = null;
        }
        if (current != null) {
            projects.add(current);
        }
        for (Project candidate : ProjectManager.getInstance().getOpenProjects()) {
            if (candidate == current || !isUsable(candidate)) {
                continue;
            }
            projects.add(candidate);
        }
        return projects;
    }

    /**
     * Sources only: the project scope contains the project's own content roots but no libraries,
     * so classes found in it are exactly the ones that can be navigated to.
     */
    @NotNull
    static GlobalSearchScope sourceScope(@NotNull Project project) {
        return GlobalSearchScope.projectScope(project);
    }

    /**
     * True when {@code project} is the window the navigation started from. Used for ordering and
     * for the "(this window)" marker in the chooser.
     */
    static boolean isCurrent(@Nullable Project current, @NotNull Project project) {
        return current != null && current == project;
    }

    private static boolean isUsable(@NotNull Project project) {
        // The default project has no content roots and would only add noise to the search and to
        // the chooser.
        return !project.isDisposed() && !project.isDefault();
    }
}
