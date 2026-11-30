package com.piper.gotosource;

import com.intellij.codeInsight.navigation.ClassImplementationsSearch;
import com.intellij.codeInsight.navigation.MethodImplementationsSearch;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.project.Project;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiMember;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.psi.util.InheritanceUtil;
import com.intellij.util.Processor;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * Finds implementations of a class or method in workspace sources, tolerating version skew
 * between the jar that the call site is compiled against and the sources in the workspace.
 * <p>
 * PSI inheritance is never trusted across versions: two copies of the same interface coming from
 * different jar versions are different PSI objects, so the platform's own implementation search
 * (which matches overriding methods against a resolved super method) silently drops them.
 * Everything here is driven by the fully qualified class name plus the erased method signature
 * from {@link SignatureMatcher}.
 * <p>
 * Two strategies are tried per window, in order:
 * <ol>
 *   <li>every source copy of the interface (same FQCN) is used as a search root, and the
 *       platform searches implementations inside that copy's own project;</li>
 *   <li>the {@code XxxService -> XxxServiceImpl} naming convention, which still works when the
 *       interface source is missing from the workspace entirely.</li>
 * </ol>
 * The strategies are resolved <em>per window</em>, not once for the whole workspace: one window
 * usually contains the interface source while another only contains the implementation, and a
 * global "first strategy that yields anything wins" rule would then hide the second window's
 * implementation completely. Windows are independent searches that happen to share a
 * configuration, so each one decides for itself how to reach its own sources.
 * <p>
 * There is deliberately no plain text scan behind these two. A word-in-text scan over every open
 * window is the slowest thing this plugin could do and it produced false positives; a navigation
 * that cannot be resolved through the indexes falls back to the platform's own action, which
 * lands on the jar — the third step of the "current project, other projects, jar" order.
 * <p>
 * Results are grouped by the window that owns them, current project first, because the same
 * source tree can be reachable from more than one project and the user needs to see where a jump
 * is going to land. Deduplication is therefore scoped to a single window as well: the same file
 * reached through two windows is two rows, because the two jumps raise different windows.
 */
final class ImplementationFinder {

    private static final Logger LOG = Logger.getInstance(ImplementationFinder.class);

    private ImplementationFinder() {
    }

    /** Implementations found in one window, in discovery order. */
    static final class Group {

        final Project project;
        final List<PsiElement> elements;

        Group(@NotNull Project project, @NotNull List<PsiElement> elements) {
            this.project = project;
            this.elements = elements;
        }
    }

    /**
     * Must be called inside a read action. Returns an empty list when nothing can be resolved, in
     * which case the caller falls back to the native action (and therefore to the jar).
     */
    @NotNull
    static List<Group> find(@Nullable PsiElement declaration) {
        List<Group> groups = new ArrayList<Group>();
        if (declaration == null) {
            return groups;
        }
        PsiClass anchorClass = Elements.containingClass(declaration);
        if (anchorClass == null) {
            return groups;
        }
        String qualifiedName = anchorClass.getQualifiedName();
        if (qualifiedName == null) {
            return groups;
        }
        List<Project> projects = OpenProjects.inWorkspace(declaration.getProject());
        if (projects.isEmpty()) {
            return groups;
        }

        LOG.info("Go to Implementation, anchor " + Elements.describe(declaration) + ", FQCN " + qualifiedName
                + ", windows [" + projectNames(projects) + "]");

        for (Project project : projects) {
            List<PsiElement> hits = collectInWindow(declaration, qualifiedName, project);
            // A copy of the declaration itself is not an implementation of it.
            hits.remove(declaration);
            if (!hits.isEmpty()) {
                groups.add(new Group(project, hits));
            }
        }
        logResult(qualifiedName, projects, groups);
        return groups;
    }

    /**
     * All implementation targets one window can reach, deduplicated inside that window only.
     * The naming convention is tried when the interface sources of this window yield nothing,
     * independently of what the other windows found.
     */
    @NotNull
    private static List<PsiElement> collectInWindow(PsiElement declaration, String qualifiedName,
                                                    Project project) {
        List<PsiElement> hits = new ArrayList<PsiElement>();
        List<PsiClass> copies = SourceLocator.findSourceClasses(project, qualifiedName);
        for (PsiClass copy : copies) {
            collectFromCopy(copy, declaration, project, hits);
        }
        String strategy = "interface sources";
        if (hits.isEmpty()) {
            strategy = "naming convention";
            collectByNamingConvention(declaration, qualifiedName, project, hits);
        }
        List<PsiElement> unique = Elements.deduplicate(hits);
        LOG.info("window " + project.getName() + ": " + unique.size() + " target(s) via " + strategy
                + ", " + copies.size() + " interface source copy/copies" + describeHits(unique));
        return unique;
    }

    /**
     * Runs the platform implementation search with a source copy of the interface as the root.
     * The copy lives in {@code project}, so the search is scoped to that project as well.
     */
    private static void collectFromCopy(PsiClass searchRoot, PsiElement declaration, Project project,
                                        final List<PsiElement> collected) {
        final PsiClass root = searchRoot;
        Processor<PsiElement> consumer = element -> {
            if (element != root && Elements.isSource(element)) {
                collected.add(element);
            }
            return true;
        };
        GlobalSearchScope scope = OpenProjects.sourceScope(project);
        if (declaration instanceof PsiClass) {
            ClassImplementationsSearch.processImplementations(searchRoot, consumer, scope);
            return;
        }
        PsiMethod rootMethod = SignatureMatcher.matchMethod(searchRoot, (PsiMethod) declaration);
        if (rootMethod == null) {
            // The method does not exist in this version of the interface; other copies may have it.
            LOG.debug("no signature match in " + searchRoot.getQualifiedName()
                    + " for " + ((PsiMethod) declaration).getName());
            return;
        }
        MethodImplementationsSearch.processImplementations(rootMethod, consumer, scope);
    }

    /**
     * Second chance for the widespread {@code FooService} / {@code FooServiceImpl} layout, which
     * still works when the interface source is missing from the workspace entirely.
     * <p>
     * The super type is checked against the FQCN, so a jar version mismatch does not matter. When
     * the check cannot resolve the hierarchy (no inheritance index) but the method signature
     * matches exactly, the candidate is still accepted — the naming convention plus an identical
     * signature is strong enough, and returning nothing here would leave a resolvable jump to the
     * jar.
     */
    private static void collectByNamingConvention(PsiElement declaration, String qualifiedName,
                                                  Project project, List<PsiElement> collected) {
        String implQualifiedName = qualifiedName + "Impl";
        for (PsiClass implClass : SourceLocator.findSourceClasses(project, implQualifiedName)) {
            boolean inheritor = InheritanceUtil.isInheritor(implClass, true, qualifiedName);
            LOG.debug("naming convention candidate " + implQualifiedName + " in " + project.getName()
                    + ", inheritorOf(" + qualifiedName + ")=" + inheritor);
            if (!(declaration instanceof PsiMethod)) {
                if (inheritor) {
                    collected.add(implClass);
                }
                continue;
            }
            PsiMethod matched = SignatureMatcher.matchMethod(implClass, (PsiMethod) declaration);
            if (matched == null) {
                continue;
            }
            if (!inheritor) {
                LOG.debug("accepted " + implQualifiedName + " despite an unresolved super type chain,"
                        + " the signature matches");
            }
            collected.add(matched);
        }
    }

    private static String projectNames(List<Project> projects) {
        StringBuilder names = new StringBuilder();
        for (Project project : projects) {
            if (names.length() > 0) {
                names.append(", ");
            }
            names.append(project.getName());
        }
        return names.toString();
    }

    /** Compact " — Class#method @ path" detail for the per-window log line. */
    private static String describeHits(List<PsiElement> elements) {
        if (elements.isEmpty()) {
            return "";
        }
        StringBuilder detail = new StringBuilder(" — ");
        for (int i = 0; i < elements.size(); i++) {
            PsiElement element = elements.get(i);
            if (i > 0) {
                detail.append(", ");
            }
            detail.append(element instanceof PsiMember
                    ? ((PsiMember) element).getName() : String.valueOf(element));
            detail.append(" @ ").append(Elements.pathOf(element));
        }
        return detail.toString();
    }

    private static void logResult(String qualifiedName, List<Project> projects, List<Group> groups) {
        int total = 0;
        StringBuilder perWindow = new StringBuilder();
        for (Group group : groups) {
            total += group.elements.size();
            if (perWindow.length() > 0) {
                perWindow.append("; ");
            }
            perWindow.append(group.project.getName()).append(": ").append(group.elements.size());
        }
        if (total == 0) {
            LOG.info("No source implementation of " + qualifiedName + " in [" + projectNames(projects)
                    + "], the native action is used");
            return;
        }
        LOG.info("Resolved " + total + " implementation target(s) of " + qualifiedName + " across "
                + groups.size() + " window(s) — " + perWindow);
    }
}
