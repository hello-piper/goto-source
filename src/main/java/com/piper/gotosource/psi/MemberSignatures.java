package com.piper.gotosource.psi;

import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiField;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.PsiSubstitutor;
import com.intellij.psi.PsiType;
import com.intellij.psi.util.MethodSignatureUtil;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Matches members across jar versions without trusting PSI identity or PSI inheritance.
 * <p>
 * Two copies of the same interface coming from different jar versions are different PSI objects,
 * and the implementation side may have no resolvable super method at all, so the platform's
 * identity-based matching silently drops them. The comparison is therefore done on <em>erased
 * parameter types</em>, and the erasure itself is delegated to
 * {@link MethodSignatureUtil#areParametersErasureEqual}: it reduces {@code List<String>} and
 * {@code Integer} to {@code List} and {@code Integer}, turns varargs into arrays, and collapses a
 * type variable to its bound instead of to a plugin-private placeholder.
 * <p>
 * The return type is deliberately not part of the comparison — a covariant override, which is
 * exactly how libraries narrow the result of a method between versions, would otherwise stop
 * matching. {@link MethodSignatureUtil#findMethodBySignature} is <em>not</em> used for the same
 * reason: it compares whole signatures, return type included.
 */
public final class MemberSignatures {

    private MemberSignatures() {
    }

    /**
     * Finds the method in {@code owner} with the same name, the same constructor flag and the same
     * erased parameter types as {@code reference}. Returns {@code null} when nothing matches, or
     * when several overloads match — an ambiguous match would navigate to the wrong declaration.
     */
    @Nullable
    public static PsiMethod findMethod(@Nullable PsiClass owner, @Nullable PsiMethod reference) {
        if (owner == null || reference == null) {
            return null;
        }
        PsiMethod matched = null;
        for (PsiMethod candidate : candidates(owner, reference)) {
            if (candidate.isConstructor() != reference.isConstructor()) {
                continue;
            }
            if (!MethodSignatureUtil.areParametersErasureEqual(candidate, reference)) {
                continue;
            }
            if (matched != null) {
                return null;
            }
            matched = candidate;
        }
        return matched;
    }

    /**
     * Fields are matched by name only: a field's type can legitimately change between versions
     * without making it a different field.
     */
    @Nullable
    public static PsiField findField(@Nullable PsiClass owner, @Nullable PsiField reference) {
        if (owner == null || reference == null) {
            return null;
        }
        return owner.findFieldByName(reference.getName(), false);
    }

    /**
     * {@code qualified.Class#method(String, int)} for a method, {@code qualified.Class(name)} for a
     * constructor, the qualified name for a class. The parameter list is the erased one, so the
     * row shows exactly the signature that was matched.
     */
    @NotNull
    public static String describe(@NotNull PsiElement target) {
        if (target instanceof PsiMethod) {
            return methodText((PsiMethod) target);
        }
        if (target instanceof PsiClass) {
            PsiClass psiClass = (PsiClass) target;
            String qualifiedName = psiClass.getQualifiedName();
            return qualifiedName != null ? qualifiedName : String.valueOf(psiClass.getName());
        }
        return PsiTargets.describe(target);
    }

    @NotNull
    private static String methodText(@NotNull PsiMethod method) {
        PsiClass owner = method.getContainingClass();
        String ownerName = "?";
        if (owner != null) {
            String simple = owner.getName();
            ownerName = simple != null ? simple : String.valueOf(owner.getQualifiedName());
        }
        StringBuilder text = new StringBuilder(ownerName);
        if (!method.isConstructor()) {
            text.append('#').append(method.getName());
        }
        text.append('(');
        PsiType[] erased = MethodSignatureUtil.calcErasedParameterTypes(
                method.getSignature(PsiSubstitutor.EMPTY));
        for (int i = 0; i < erased.length; i++) {
            if (i > 0) {
                text.append(", ");
            }
            text.append(erased[i].getPresentableText());
        }
        return text.append(')').toString();
    }

    /** Overloads to compare against: the constructors, or the methods of that name. */
    @NotNull
    private static PsiMethod[] candidates(@NotNull PsiClass owner, @NotNull PsiMethod reference) {
        return reference.isConstructor()
                ? owner.getConstructors()
                : owner.findMethodsByName(reference.getName(), false);
    }
}
