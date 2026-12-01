package com.piper.gotosource.search;

import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.project.Project;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiCompiledFile;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiField;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiJavaFile;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.PsiReference;
import com.piper.gotosource.psi.MemberSignatures;
import com.piper.gotosource.psi.PsiTargets;
import com.piper.gotosource.psi.SourceClassIndex;
import com.piper.gotosource.workspace.Workspace;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * Resolves "Go to Declaration" (Ctrl+Click, Ctrl+B) to workspace sources, grouped by the window
 * that owns them.
 * <p>
 * The declaration is only taken over when the reference at the caret resolves into a
 * <em>compiled</em> member: an element that already lives in source is left to the platform, which
 * is what keeps Ctrl+B usable as "show usages" and leaves every other navigation untouched.
 * <p>
 * From there on the logic is the same as for implementations: the fully qualified name of the
 * container is looked up in every open window, and the member is mapped onto each source copy by
 * erased signature. One window means one jump; several windows mean a chooser, because the jump
 * raises a window and that is what the user is choosing between.
 */
public final class DeclarationSearch {

    private static final Logger LOG = Logger.getInstance(DeclarationSearch.class);

    /** Maximum number of ancestor levels to walk up, to avoid looping on a malformed syntax tree. */
    private static final int MAX_ANCESTOR_DEPTH = 15;

    private DeclarationSearch() {
    }

    /**
     * Must be called inside a read action. Empty when the caret is not on a reference into a jar,
     * in which case the caller leaves the navigation to the platform.
     */
    @NotNull
    public static List<WindowTargets> find(@Nullable Project project, @Nullable PsiElement elementAtCaret) {
        List<WindowTargets> groups = new ArrayList<WindowTargets>(2);
        if (project == null || elementAtCaret == null) {
            return groups;
        }
        if (!(elementAtCaret.getContainingFile() instanceof PsiJavaFile)) {
            return groups;
        }
        PsiElement libraryMember = libraryReference(elementAtCaret);
        if (libraryMember == null) {
            return groups;
        }
        PsiClass owner = PsiTargets.ownerOf(libraryMember);
        String qualifiedName = owner == null ? null : owner.getQualifiedName();
        if (qualifiedName == null) {
            return groups;
        }
        for (Project window : Workspace.windows(project)) {
            List<PsiElement> targets = new ArrayList<PsiElement>(2);
            for (PsiClass copy : SourceClassIndex.find(window, qualifiedName)) {
                targets.add(mapOnto(libraryMember, copy));
            }
            List<PsiElement> unique = PsiTargets.distinct(targets);
            if (!unique.isEmpty()) {
                groups.add(new WindowTargets(window, unique));
            }
        }
        logOutcome(qualifiedName, groups);
        return groups;
    }

    /**
     * Walks up from the leaf element at the caret until it finds the first reference that resolves
     * to a member coming from a jar.
     */
    @Nullable
    private static PsiElement libraryReference(@NotNull PsiElement leafElement) {
        PsiElement element = leafElement;
        for (int depth = 0;
             depth < MAX_ANCESTOR_DEPTH && element != null && !(element instanceof PsiFile);
             element = element.getParent(), depth++) {
            PsiElement target = resolveLibraryMember(element);
            if (target != null) {
                return target;
            }
        }
        return null;
    }

    /**
     * Checks the element's own reference first, then the references it carries — PSI may expose
     * several reference chains at the same position.
     */
    @Nullable
    private static PsiElement resolveLibraryMember(@NotNull PsiElement element) {
        if (element instanceof PsiReference) {
            PsiElement target = asLibraryMember(((PsiReference) element).resolve());
            if (target != null) {
                return target;
            }
        }
        for (PsiReference reference : element.getReferences()) {
            if (reference == element) {
                continue;
            }
            PsiElement target = asLibraryMember(reference.resolve());
            if (target != null) {
                return target;
            }
        }
        return null;
    }

    /**
     * Accepts only classes, methods and fields that come from compiled output
     * ({@link PsiCompiledFile}, i.e. a jar or a class directory).
     */
    @Nullable
    private static PsiElement asLibraryMember(@Nullable PsiElement resolved) {
        PsiClass containingClass = PsiTargets.ownerOf(resolved);
        if (containingClass == null) {
            return null;
        }
        PsiFile file = containingClass.getContainingFile();
        if (file == null || !(file instanceof PsiCompiledFile)) {
            return null;
        }
        if (resolved instanceof PsiClass || resolved instanceof PsiMethod || resolved instanceof PsiField) {
            return resolved;
        }
        return null;
    }

    /**
     * Maps a member from the jar onto the corresponding member of the source class: methods by
     * erased signature, fields by name, and the class itself when no member matches — so the user
     * always lands somewhere in source.
     */
    @NotNull
    private static PsiElement mapOnto(@NotNull PsiElement member, @NotNull PsiClass sourceClass) {
        if (member instanceof PsiMethod) {
            PsiMethod matched = MemberSignatures.findMethod(sourceClass, (PsiMethod) member);
            return matched != null ? matched : sourceClass;
        }
        if (member instanceof PsiField) {
            PsiField matched = MemberSignatures.findField(sourceClass, (PsiField) member);
            return matched != null ? matched : sourceClass;
        }
        return sourceClass;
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
        LOG.debug("GotoSource declaration " + qualifiedName + " -> " + total
                + " target(s) in " + groups.size() + " window(s) [" + perWindow + "]");
    }

    /** True when several windows hold a copy: used by the extension point for its own log line. */
    public static boolean isAmbiguous(@NotNull List<WindowTargets> groups) {
        return groups.size() > 1;
    }

    /** The first target of the first group, or {@code null}; first group is the current window. */
    @Nullable
    public static PsiElement nearest(@NotNull List<WindowTargets> groups) {
        for (WindowTargets group : groups) {
            if (!group.targets().isEmpty()) {
                return group.targets().get(0);
            }
        }
        return null;
    }
}
