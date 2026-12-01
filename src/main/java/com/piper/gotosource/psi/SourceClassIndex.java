package com.piper.gotosource.psi;

import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.JavaPsiFacade;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiCompiledFile;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiJavaFile;
import com.intellij.psi.PsiManager;
import com.intellij.psi.search.FilenameIndex;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.psi.search.GlobalSearchScopes;
import com.intellij.psi.search.PsiShortNamesCache;
import com.piper.gotosource.workspace.Workspace;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * Resolves a fully qualified class name to source PSI inside one window.
 * <p>
 * Three lookups are chained, cheapest first, and each one only runs when the previous found
 * nothing:
 * <ol>
 *   <li>the class index ({@link JavaPsiFacade#findClasses}) — exact, served from stubs;</li>
 *   <li>the short name index ({@link PsiShortNamesCache#getClassesByName}) — also stub based, so
 *       it never parses a file either, and it reaches inner classes whose qualified name the class
 *       index files under the outer class;</li>
 *   <li>the file name index plus one PSI parse — the only lookup that can load a syntax tree, and
 *       the only one that works for a plain folder opened as a project, where the {@code .java}
 *       files sit under the content root but no module source root was configured.</li>
 * </ol>
 * The third step is the reason this class exists at all: without it the plugin silently does
 * nothing in the "one parent directory, several modules, nothing imported" layout. It is kept
 * last, it runs only for a class that the two indexes could not name, and it loads the tree of a
 * single candidate file per package-name segment rather than walking the project.
 */
public final class SourceClassIndex {

    private static final Logger LOG = Logger.getInstance(SourceClassIndex.class);

    private SourceClassIndex() {
    }

    /**
     * All source copies of a class inside {@code window}. Empty when the class only exists as a
     * compiled artifact. Must be called inside a read action.
     */
    @NotNull
    public static List<PsiClass> find(@Nullable Project window, @NotNull String qualifiedName) {
        List<PsiClass> found = new ArrayList<PsiClass>(2);
        if (window == null || window.isDisposed() || qualifiedName.isEmpty()) {
            return found;
        }
        GlobalSearchScope scope = Workspace.sources(window);
        List<String> simpleNames = simpleNames(qualifiedName);

        for (PsiClass candidate : JavaPsiFacade.getInstance(window).findClasses(qualifiedName, scope)) {
            addIfSource(candidate, found);
        }
        if (!found.isEmpty()) {
            return found;
        }

        PsiShortNamesCache shortNames = PsiShortNamesCache.getInstance(window);
        for (String simpleName : simpleNames) {
            for (PsiClass candidate : shortNames.getClassesByName(simpleName, scope)) {
                if (qualifiedName.equals(candidate.getQualifiedName())) {
                    addIfSource(candidate, found);
                }
            }
            if (!found.isEmpty()) {
                return found;
            }
        }

        findThroughFiles(window, qualifiedName, simpleNames, scope, found);
        if (!found.isEmpty() && LOG.isDebugEnabled()) {
            // Reaching this branch means the window has no usable source root: the class index is
            // empty and the file had to be parsed. Worth a line, because it also explains why
            // "Go to Class" cannot find the same file.
            LOG.debug("GotoSource: " + qualifiedName
                    + " was resolved through the file name index, the window has no source root");
        }
        return found;
    }

    /**
     * Single-result convenience wrapper: the first source copy, or {@code null}.
     */
    @Nullable
    public static PsiClass findFirst(@Nullable Project window, @NotNull String qualifiedName) {
        List<PsiClass> classes = find(window, qualifiedName);
        return classes.isEmpty() ? null : classes.get(0);
    }

    /**
     * Last resort: locate candidate files by name and parse them. The project scope is tried
     * first because it honours excluded folders (build output, for example); the base path
     * directory is added on top, since for a folder opened without importing anything that
     * directory is the only reliable description of "this window".
     */
    private static void findThroughFiles(@NotNull Project window, @NotNull String qualifiedName,
                                         @NotNull List<String> simpleNames,
                                         @NotNull GlobalSearchScope projectScope,
                                         @NotNull List<PsiClass> found) {
        for (GlobalSearchScope scope : fallbackScopes(window, projectScope)) {
            PsiManager manager = PsiManager.getInstance(window);
            for (String simpleName : simpleNames) {
                for (VirtualFile file : FilenameIndex.getVirtualFilesByName(simpleName + ".java", scope)) {
                    PsiFile psiFile = manager.findFile(file);
                    if (!(psiFile instanceof PsiJavaFile)) {
                        continue;
                    }
                    for (PsiClass topLevel : ((PsiJavaFile) psiFile).getClasses()) {
                        collectMatching(topLevel, qualifiedName, found);
                    }
                }
                if (!found.isEmpty()) {
                    return;
                }
            }
        }
    }

    @NotNull
    private static List<GlobalSearchScope> fallbackScopes(@NotNull Project window,
                                                          @NotNull GlobalSearchScope projectScope) {
        List<GlobalSearchScope> scopes = new ArrayList<GlobalSearchScope>(2);
        scopes.add(projectScope);
        String basePath = window.getBasePath();
        if (basePath == null || basePath.isEmpty()) {
            return scopes;
        }
        VirtualFile baseDir = LocalFileSystem.getInstance().findFileByPath(basePath);
        if (baseDir == null) {
            return scopes;
        }
        GlobalSearchScope directoryScope = GlobalSearchScopes.directoryScope(window, baseDir, true);
        if (!directoryScope.equals(projectScope)) {
            scopes.add(directoryScope);
        }
        return scopes;
    }

    /**
     * Class-named segments of the qualified name, innermost first. Segments starting with a
     * lowercase letter are package names and stop the walk, so {@code a.b.Outer.Inner} yields
     * {@code Inner} and then {@code Outer} — an inner class lives in the file of its outermost
     * class.
     */
    @NotNull
    private static List<String> simpleNames(@NotNull String qualifiedName) {
        List<String> names = new ArrayList<String>(2);
        String[] segments = qualifiedName.split("\\.");
        for (int i = segments.length - 1; i >= 0; i--) {
            String segment = segments[i];
            if (segment.isEmpty() || !Character.isUpperCase(segment.charAt(0))) {
                break;
            }
            names.add(segment);
        }
        return names;
    }

    /**
     * Classes declared in the file whose fully qualified name matches exactly. Comparing names
     * instead of trusting the file name keeps a stray same-named class in another package from
     * being picked up.
     */
    private static void collectMatching(@Nullable PsiClass candidate, @NotNull String qualifiedName,
                                        @NotNull List<PsiClass> found) {
        if (candidate == null) {
            return;
        }
        if (qualifiedName.equals(candidate.getQualifiedName())) {
            addIfSource(candidate, found);
        }
        for (PsiClass inner : candidate.getInnerClasses()) {
            collectMatching(inner, qualifiedName, found);
        }
    }

    private static void addIfSource(@Nullable PsiClass candidate, @NotNull List<PsiClass> found) {
        if (candidate == null || found.contains(candidate)) {
            return;
        }
        PsiFile file = candidate.getContainingFile();
        if (file == null || file instanceof PsiCompiledFile) {
            return;
        }
        found.add(candidate);
    }
}
