package com.piper.gotosource.search;

import com.intellij.codeInsight.navigation.ClassImplementationsSearch;
import com.intellij.codeInsight.navigation.MethodImplementationsSearch;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.project.Project;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.psi.util.InheritanceUtil;
import com.intellij.util.Processor;
import com.piper.gotosource.psi.MemberSignatures;
import com.piper.gotosource.psi.PsiTargets;
import com.piper.gotosource.psi.SourceClassIndex;
import com.piper.gotosource.workspace.Workspace;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * Finds implementations of a class or method in workspace sources, tolerating version skew
 * between the jar that the call site is compiled against and the sources in the workspace.
 * <p>
 * PSI inheritance is never trusted across versions: two copies of the same interface coming from
 * different jar versions are different PSI objects, so the platform's own implementation search —
 * which matches an overriding method against a <em>resolved</em> super method — silently drops
 * them. Everything here is driven by the fully qualified class name plus the erased method
 * signature from {@link MemberSignatures}, and the actual traversal is delegated to the platform
 * searches {@link ClassImplementationsSearch} and {@link MethodImplementationsSearch}, run once per
 * source copy of the declaration.
 * <p>
 * Two strategies are tried per window, in order:
 * <ol>
 *   <li>every source copy of the interface (same FQCN) is used as a search root, and the platform
 *       searches implementations inside that copy's own window;</li>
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
 * that cannot be resolved through the indexes falls back to the platform's own action, which lands
 * on the jar — the third step of the "current window, other windows, jar" order.
 */
public final class ImplementationSearch {

    private static final Logger LOG = Logger.getInstance(ImplementationSearch.class);

    private ImplementationSearch() {
    }

    /**
     * Must be called inside a read action. Returns an empty list when nothing can be resolved, in
     * which case the caller falls back to the platform action (and therefore to the jar).
     */
    @NotNull
    public static List<WindowTargets> find(@Nullable PsiElement declaration) {
        List<WindowTargets> groups = new ArrayList<WindowTargets>(2);
        if (declaration == null) {
            return groups;
        }
        PsiClass anchor = PsiTargets.ownerOf(declaration);
        String qualifiedName = anchor == null ? null : anchor.getQualifiedName();
        if (qualifiedName == null) {
            return groups;
        }
        for (Project window : Workspace.windows(declaration.getProject())) {
            List<PsiElement> hits = inWindow(declaration, qualifiedName, window);
            // A copy of the declaration itself is not an implementation of it.
            hits.remove(declaration);
            if (!hits.isEmpty()) {
                groups.add(new WindowTargets(window, hits));
            }
        }
        logOutcome(qualifiedName, groups);
        return groups;
    }

    /**
     * All implementation targets one window can reach, deduplicated inside that window only. The
     * naming convention is tried when the interface sources of this window yield nothing,
     * independently of what the other windows found.
     */
    @NotNull
    private static List<PsiElement> inWindow(@NotNull PsiElement declaration, @NotNull String qualifiedName,
                                             @NotNull Project window) {
        List<PsiElement> hits = new ArrayList<PsiElement>(2);
        for (PsiClass copy : SourceClassIndex.find(window, qualifiedName)) {
            collectFromCopy(copy, declaration, window, hits);
        }
        if (hits.isEmpty()) {
            collectByNamingConvention(declaration, qualifiedName, window, hits);
        }
        return PsiTargets.distinct(hits);
    }

    /**
     * Runs the platform implementation search with a source copy of the interface as the root. The
     * copy lives in {@code window}, so the search is scoped to that window as well.
     */
    private static void collectFromCopy(@NotNull final PsiClass searchRoot, @NotNull PsiElement declaration,
                                        @NotNull Project window, @NotNull List<PsiElement> collected) {
        Processor<PsiElement> consumer = element -> {
            if (element != searchRoot && PsiTargets.isSource(element)) {
                collected.add(element);
            }
            return true;
        };
        GlobalSearchScope scope = Workspace.sources(window);
        if (declaration instanceof PsiClass) {
            ClassImplementationsSearch.processImplementations(searchRoot, consumer, scope);
            return;
        }
        PsiMethod rootMethod = MemberSignatures.findMethod(searchRoot, (PsiMethod) declaration);
        if (rootMethod == null) {
            // The method does not exist in this version of the interface; other copies may have it.
            if (LOG.isDebugEnabled()) {
                LOG.debug("GotoSource: no signature match in " + searchRoot.getQualifiedName()
                        + " for " + ((PsiMethod) declaration).getName());
            }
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
    private static void collectByNamingConvention(@NotNull PsiElement declaration, @NotNull String qualifiedName,
                                                  @NotNull Project window, @NotNull List<PsiElement> collected) {
        for (PsiClass implClass : SourceClassIndex.find(window, qualifiedName + "Impl")) {
            boolean inheritor = InheritanceUtil.isInheritor(implClass, true, qualifiedName);
            if (!(declaration instanceof PsiMethod)) {
                if (inheritor) {
                    collected.add(implClass);
                }
                continue;
            }
            PsiMethod matched = MemberSignatures.findMethod(implClass, (PsiMethod) declaration);
            if (matched == null) {
                continue;
            }
            if (!inheritor && LOG.isDebugEnabled()) {
                LOG.debug("GotoSource: accepted " + implClass.getQualifiedName()
                        + " despite an unresolved super type chain, the signature matches");
            }
            collected.add(matched);
        }
    }

    private static void logOutcome(@NotNull String qualifiedName, @NotNull List<WindowTargets> groups) {
        if (!LOG.isDebugEnabled()) {
            return;
        }
        int total = 0;
        StringBuilder perWindow = new StringBuilder();
        for (WindowTargets group : groups) {
            total += group.size();
            if (perWindow.length() > 0) {
                perWindow.append("; ");
            }
            perWindow.append(group.window().getName()).append(": ").append(group.size());
        }
        LOG.debug("GotoSource implementation " + qualifiedName + " -> " + total
                + " target(s) in " + groups.size() + " window(s) [" + perWindow + "]");
    }
}
