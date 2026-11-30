package com.piper.gotosource;

import com.intellij.codeInsight.navigation.NavigationUtil;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.wm.WindowManager;
import com.intellij.psi.PsiElement;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.JFrame;
import java.awt.Frame;

/**
 * Single navigation entry point for both shortcuts.
 * <p>
 * Opening a file that belongs to another window is handled by the platform: the editor is opened
 * in the file's own {@code FileEditorManager}, not in the window the shortcut was pressed in. What
 * the platform does <em>not</em> guarantee is that the other window is raised, so the user can end
 * up on the right file in a window that stays behind the current one. That is what
 * {@link #focusWindow} adds.
 * <p>
 * Navigation tolerates a window closing mid-flight: the target may be disposed by the time the
 * editor tries to open, which is logged and otherwise ignored rather than failing the action.
 */
final class Navigator {

    private static final Logger LOG = Logger.getInstance(Navigator.class);

    private Navigator() {
    }

    /**
     * Opens {@code target} in the window that owns it and brings that window to the front.
     *
     * @param context the project the navigation started from, used to decide whether the window
     *                has to be raised at all
     */
    static void navigate(@Nullable Project context, @NotNull PsiElement target) {
        Project targetProject = targetProject(target);
        if (targetProject == null) {
            LOG.debug("GotoSource: target has no live project, navigation skipped");
            return;
        }
        try {
            NavigationUtil.activateFileWithPsiElement(target, true);
        } catch (Exception e) {
            LOG.debug("GotoSource: navigation to " + target
                    + " failed, the window may have been closed", e);
            return;
        }
        // Same window: the editor already has focus, raising the frame would only cause a flicker.
        if (targetProject != context) {
            focusWindow(targetProject);
        }
    }

    @Nullable
    private static Project targetProject(@NotNull PsiElement target) {
        try {
            Project project = target.getProject();
            return project.isDisposed() ? null : project;
        } catch (Exception e) {
            return null;
        }
    }

    private static void focusWindow(@NotNull Project project) {
        try {
            // The platform returns the AWT frame of the window that hosts the project; it is null
            // for a project that has no window (closed between the search and the jump).
            JFrame window = WindowManager.getInstance().getFrame(project);
            if (window == null) {
                return;
            }
            int state = window.getExtendedState();
            if ((state & Frame.ICONIFIED) != 0) {
                window.setExtendedState(state & ~Frame.ICONIFIED);
            }
            window.setVisible(true);
            window.toFront();
        } catch (Exception e) {
            // A window that disappeared between the search and the jump is not worth interrupting
            // the user for: the file was already opened by the platform.
            LOG.debug("GotoSource: could not raise the window of project "
                    + project.getName(), e);
        }
    }
}
