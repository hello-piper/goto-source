package com.piper.gotosource;

import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiCompiledFile;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiMember;
import com.intellij.psi.PsiMethod;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * PSI facts the two navigation paths share: where an element lives, how it is described, and how
 * duplicate targets are recognised.
 * <p>
 * Both paths group their results per window and therefore need the same idea of "the same
 * target": deduplication is by file path plus erased signature, never by PSI identity. The same
 * file reached through two projects yields two distinct PSI instances, so {@code equals} would
 * report duplicates that are not duplicates, while PSI identity would report duplicates that are.
 */
final class Elements {

    private Elements() {
    }

    /** True when the element comes from source, not from a jar or a class directory. */
    static boolean isSource(@Nullable PsiElement element) {
        if (element == null) {
            return false;
        }
        PsiFile file = element.getContainingFile();
        return file != null && !(file instanceof PsiCompiledFile);
    }

    /** Path of the file holding the element, or {@code "?"} when there is no virtual file. */
    static String pathOf(@Nullable PsiElement element) {
        PsiFile file = element == null ? null : element.getContainingFile();
        return file == null || file.getVirtualFile() == null ? "?" : file.getVirtualFile().getPath();
    }

    /**
     * {@code qualified.Class#method(String, int)} for a method, the qualified name for a class.
     * Used both as the log identity and as the deduplication key.
     */
    static String describe(PsiElement element) {
        PsiClass owner = containingClass(element);
        String ownerName = owner == null ? "?" : String.valueOf(owner.getQualifiedName());
        if (element instanceof PsiMethod) {
            PsiMethod method = (PsiMethod) element;
            return ownerName + "#" + method.getName()
                    + SignatureMatcher.erasedParameterNames(method);
        }
        return ownerName;
    }

    /** The class the element belongs to: the element itself for a class, otherwise its owner. */
    @Nullable
    static PsiClass containingClass(@Nullable PsiElement element) {
        if (element instanceof PsiClass) {
            return (PsiClass) element;
        }
        if (element instanceof PsiMember) {
            return ((PsiMember) element).getContainingClass();
        }
        return null;
    }

    /**
     * Removes targets reached twice inside one window, keeping the first occurrence.
     */
    static List<PsiElement> deduplicate(List<PsiElement> elements) {
        List<PsiElement> unique = new ArrayList<PsiElement>();
        Set<String> seen = new HashSet<String>();
        for (PsiElement element : elements) {
            PsiFile file = element == null ? null : element.getContainingFile();
            if (file == null || file.getVirtualFile() == null) {
                continue;
            }
            String key = file.getVirtualFile().getPath() + "|" + describe(element);
            if (!seen.add(key)) {
                continue;
            }
            unique.add(element);
        }
        return unique;
    }
}
