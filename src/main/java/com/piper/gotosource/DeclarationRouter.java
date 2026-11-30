package com.piper.gotosource;

import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.project.Project;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiCompiledFile;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiField;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiJavaFile;
import com.intellij.psi.PsiMember;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.PsiReference;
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
final class DeclarationRouter {

    private static final Logger LOG = Logger.getInstance(DeclarationRouter.class);

    /** Maximum number of ancestor levels to walk up, to avoid looping on a malformed syntax tree. */
    private static final int MAX_ANCESTOR_DEPTH = 15;

    private DeclarationRouter() {
    }

    /**
     * Must be called inside a read action. Empty when the caret is not on a reference into a jar,
     * in which case the caller leaves the navigation to the platform.
     */
    @NotNull
    static List<ImplementationFinder.Group> find(@Nullable Project project,
                                                          @Nullable PsiElement elementAtCaret) {
        List<ImplementationFinder.Group> groups =
                new ArrayList<ImplementationFinder.Group>();
        if (project == null || elementAtCaret == null) {
            return groups;
        }
        if (!(elementAtCaret.getContainingFile() instanceof PsiJavaFile)) {
            return groups;
        }
        PsiElement libraryMember = findLibraryMemberReference(elementAtCaret);
        if (libraryMember == null) {
            return groups;
        }
        String qualifiedName = containingQualifiedName(libraryMember);
        if (qualifiedName == null) {
            return groups;
        }
        List<Project> projects = OpenProjects.inWorkspace(project);
        if (projects.isEmpty()) {
            return groups;
        }
        LOG.info("Go to Declaration, member " + Elements.describe(libraryMember)
                + ", FQCN " + qualifiedName + ", windows [" + projectNames(projects) + "]");

        for (Project window : projects) {
            List<PsiElement> hits = new ArrayList<PsiElement>();
            List<PsiClass> copies = SourceLocator.findSourceClasses(window, qualifiedName);
            for (PsiClass copy : copies) {
                hits.add(mapMember(libraryMember, copy));
            }
            List<PsiElement> unique = Elements.deduplicate(hits);
            LOG.info("window " + window.getName() + ": " + unique.size() + " target(s), "
                    + copies.size() + " source copy/copies" + describeHits(unique));
            if (!unique.isEmpty()) {
                groups.add(new ImplementationFinder.Group(window, unique));
            }
        }
        logResult(qualifiedName, projects, groups);
        return groups;
    }

    /**
     * Walks up from the leaf element at the caret until it finds the first reference that resolves
     * to a member coming from a jar.
     */
    @Nullable
    private static PsiElement findLibraryMemberReference(PsiElement leafElement) {
        PsiElement element = leafElement;
        for (int depth = 0; depth < MAX_ANCESTOR_DEPTH && element != null && !(element instanceof PsiFile);
             element = element.getParent(), depth++) {
            PsiElement target = resolveLibraryMember(element);
            if (target != null) {
                return target;
            }
        }
        return null;
    }

    /**
     * Checks the element's own reference first, then the references it carries
     * (PSI may expose several reference chains at the same position).
     */
    @Nullable
    private static PsiElement resolveLibraryMember(PsiElement element) {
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
     * (PsiCompiledFile, i.e. a jar or a class directory).
     */
    @Nullable
    private static PsiElement asLibraryMember(@Nullable PsiElement resolved) {
        PsiClass containingClass = Elements.containingClass(resolved);
        if (containingClass == null || !inCompiledClassFile(containingClass)) {
            return null;
        }
        if (resolved instanceof PsiClass || resolved instanceof PsiMethod || resolved instanceof PsiField) {
            return resolved;
        }
        return null;
    }

    private static boolean inCompiledClassFile(PsiElement member) {
        return member.getContainingFile() instanceof PsiCompiledFile;
    }

    @Nullable
    private static String containingQualifiedName(PsiElement member) {
        PsiClass containingClass = Elements.containingClass(member);
        return containingClass == null ? null : containingClass.getQualifiedName();
    }

    /**
     * Maps a member from the jar onto the corresponding member of the source class: methods by
     * erased signature, fields by name, and the class itself when no member matches — so the user
     * always lands somewhere in source.
     */
    @NotNull
    private static PsiElement mapMember(PsiElement member, PsiClass sourceClass) {
        if (member instanceof PsiMethod) {
            PsiMethod matched = SignatureMatcher.matchMethod(sourceClass, (PsiMethod) member);
            return matched != null ? matched : sourceClass;
        }
        if (member instanceof PsiField) {
            PsiField matched = SignatureMatcher.matchField(sourceClass, (PsiField) member);
            return matched != null ? matched : sourceClass;
        }
        return sourceClass;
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

    /** Compact " — member @ path" detail for the per-window log line. */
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

    private static void logResult(String qualifiedName, List<Project> projects,
                                  List<ImplementationFinder.Group> groups) {
        int total = 0;
        StringBuilder perWindow = new StringBuilder();
        for (ImplementationFinder.Group group : groups) {
            total += group.elements.size();
            if (perWindow.length() > 0) {
                perWindow.append("; ");
            }
            perWindow.append(group.project.getName()).append(": ").append(group.elements.size());
        }
        if (total == 0) {
            LOG.info("No workspace source for " + qualifiedName + " in [" + projectNames(projects)
                    + "], the platform handles the navigation");
            return;
        }
        LOG.info("Resolved " + total + " declaration target(s) of " + qualifiedName + " across "
                + groups.size() + " window(s) — " + perWindow);
    }
}
