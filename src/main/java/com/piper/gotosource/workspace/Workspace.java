package com.piper.gotosource.workspace;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.project.ProjectManager;
import com.intellij.psi.search.GlobalSearchScope;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * The set of windows one navigation may look into: every project open in this IDE process, with
 * the project the navigation started from first.
 * <p>
 * "Open in this IDE process" <em>is</em> the definition of the workspace here. It matches how the
 * plugin is used: one window per repository, several windows open at once, and a call site in one
 * window whose implementation lives in another. Deriving the scope from paths instead (a base
 * path, its parent folder, sibling folders) was tried and dropped — it either missed the case
 * where the related project sits elsewhere on disk, or dragged in unrelated projects that happened
 * to share a parent folder.
 * <p>
 * Nothing is cached. {@link ProjectManager#getOpenProjects()} is the live list, so opening or
 * closing a window is reflected by the very next navigation, and there is no state that could go
 * stale or outlive the window it describes. Disposed projects are collapsed <em>before</em> use,
 * because a window can be closed between the call and the search.
 */
public final class Workspace {

    private Workspace() {
    }

    /**
     * Windows to search, current first, then the other open ones in the order the platform reports
     * them. Never {@code null}; empty only when nothing usable is open.
     */
    @NotNull
    public static List<Project> windows(@Nullable Project current) {
        List<Project> windows = new ArrayList<Project>(4);
        Project first = usable(current) ? current : null;
        if (first != null) {
            windows.add(first);
        }
        for (Project candidate : ProjectManager.getInstance().getOpenProjects()) {
            if (candidate == first || !usable(candidate)) {
                continue;
            }
            windows.add(candidate);
        }
        return windows;
    }

    /**
     * Sources only: the project scope holds the window's own content roots but no libraries, so
     * every class found in it is one that can actually be opened. This is also the scope the
     * platform's own navigation uses, which keeps this plugin consistent with "Go to Class".
     */
    @NotNull
    public static GlobalSearchScope sources(@NotNull Project window) {
        return GlobalSearchScope.projectScope(window);
    }

    /** True when {@code window} is the one the navigation started from. */
    public static boolean isCurrent(@Nullable Project current, @NotNull Project window) {
        return current != null && current == window;
    }

    private static boolean usable(@Nullable Project project) {
        // The default project has no content roots: it would only add noise to the search and to
        // the chooser.
        return project != null && !project.isDisposed() && !project.isDefault();
    }
}
