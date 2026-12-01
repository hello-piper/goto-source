package com.piper.gotosource.psi;

import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiCompiledFile;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiField;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiMember;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

/**
 * The PSI facts both navigation paths share: where an element lives, which class owns it, and how
 * duplicate targets are recognised.
 * <p>
 * Both paths group their results per window, so deduplication never has to look beyond one
 * project — and inside one project PSI is canonical: {@code PsiManager} hands out one
 * {@code PsiFile} per {@code VirtualFile}, and a node of its tree is one object for as long as the
 * file is unchanged. The same method reached twice by two different searches is therefore the very
 * same instance, which makes identity the exact test and the cheapest one — no keys to build, no
 * strings to keep alive.
 * <p>
 * This replaces a {@code path + "|" + signature} string key per candidate. That scheme allocated
 * two strings for every target of every window, only to throw them away once the search returned.
 */
public final class PsiTargets {

    private PsiTargets() {
    }

    /** True when the element comes from source, not from a jar or a class directory. */
    public static boolean isSource(@Nullable PsiElement element) {
        if (element == null) {
            return false;
        }
        PsiFile file = element.getContainingFile();
        return file != null && !(file instanceof PsiCompiledFile);
    }

    /** Path of the file holding the element, or {@code "?"} when there is no virtual file. */
    @NotNull
    public static String pathOf(@Nullable PsiElement element) {
        PsiFile file = element == null ? null : element.getContainingFile();
        return file == null || file.getVirtualFile() == null ? "?" : file.getVirtualFile().getPath();
    }

    /** The class the element belongs to: the element itself for a class, otherwise its owner. */
    @Nullable
    public static PsiClass ownerOf(@Nullable PsiElement element) {
        if (element instanceof PsiClass) {
            return (PsiClass) element;
        }
        if (element instanceof PsiMember) {
            return ((PsiMember) element).getContainingClass();
        }
        return null;
    }

    /** Short identity for a log line: {@code qualified.Class} or {@code qualified.Class#member}. */
    @NotNull
    public static String describe(@Nullable PsiElement element) {
        if (element == null) {
            return "?";
        }
        PsiClass owner = ownerOf(element);
        String ownerName = owner == null ? "?" : String.valueOf(owner.getQualifiedName());
        if (element instanceof PsiMember && !(element instanceof PsiClass)) {
            return ownerName + "#" + ((PsiMember) element).getName();
        }
        return ownerName;
    }

    /**
     * Removes targets reached twice inside one window, keeping the first occurrence and the
     * discovery order. Identity comparison is valid here for the reason given on the class, and it
     * keeps the whole operation free of temporary keys.
     */
    @NotNull
    public static List<PsiElement> distinct(@NotNull List<PsiElement> elements) {
        List<PsiElement> unique = new ArrayList<PsiElement>(elements.size());
        Set<PsiElement> seen = Collections.newSetFromMap(new IdentityHashMap<PsiElement, Boolean>());
        for (PsiElement element : elements) {
            if (!openable(element)) {
                continue;
            }
            if (seen.add(element)) {
                unique.add(element);
            }
        }
        return unique;
    }

    /** True for a field, method or class that has a file the editor can be opened on. */
    private static boolean openable(@Nullable PsiElement element) {
        if (!(element instanceof PsiMember)) {
            return false;
        }
        PsiFile file = element.getContainingFile();
        return file != null && file.getVirtualFile() != null;
    }

    /** True when the element is a field; kept here so the callers share one definition. */
    public static boolean isField(@Nullable PsiElement element) {
        return element instanceof PsiField;
    }
}
