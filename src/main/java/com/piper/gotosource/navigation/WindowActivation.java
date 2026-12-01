package com.piper.gotosource.navigation;

import com.intellij.codeInsight.navigation.NavigationUtil;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.wm.WindowManager;
import com.intellij.psi.PsiElement;
import com.piper.gotosource.workspace.Workspace;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.JFrame;
import java.awt.Frame;

/**
 * The last step of every navigation: open the target and, when it belongs to another window, bring
 * that window to the front.
 * <p>
 * Opening a file that belongs to another window is handled by the platform — the editor is opened
 * in the file's own {@code FileEditorManager}, not in the window the shortcut was pressed in. What
 * the platform does <em>not</em> guarantee is that the other window is raised, so the user can end
 * up on the right file in a window that stays behind the current one. That is what
 * {@link #focus} adds, and it is the whole reason this class exists: navigation itself is one
 * platform call.
 * <p>
 * Navigation tolerates a window closing mid-flight: the target may be disposed by the time the
 * editor tries to open, which is logged and otherwise ignored rather than failing the action.
 */
public final class WindowActivation {

    private static final Logger LOG = Logger.getInstance(WindowActivation.class);

    private WindowActivation() {
    }

    /**
     * Opens {@code target} in the window that owns it and, when that is not the window the
     * navigation started from, brings it to the front.
     *
     * @param context the window the navigation started from; {@code null} when unknown, in which
     *                case the target window is raised unconditionally
     */
    public static void open(@Nullable Project context, @NotNull PsiElement target) {
        Project owner = liveProject(target);
        if (owner == null) {
            LOG.debug("GotoSource: target has no live window, navigation skipped");
            return;
        }
        try {
            NavigationUtil.activateFileWithPsiElement(target, true);
        } catch (Exception e) {
            // A window that disappeared between the search and the jump is not worth interrupting
            // the user for.
            if (LOG.isDebugEnabled()) {
                LOG.debug("GotoSource: navigation to " + target + " failed", e);
            }
            return;
        }
        // Same window: the editor already has focus, raising the frame would only cause a flicker.
        if (!Workspace.isCurrent(context, owner)) {
            focus(owner);
        }
    }

    @Nullable
    private static Project liveProject(@NotNull PsiElement target) {
        try {
            Project project = target.getProject();
            return project.isDisposed() ? null : project;
        } catch (Exception e) {
            return null;
        }
    }

    private static void focus(@NotNull Project window) {
        try {
            // The platform returns the AWT frame of the window that hosts the project; it is null
            // for a project that has no window (closed between the search and the jump).
            JFrame frame = WindowManager.getInstance().getFrame(window);
            if (frame == null) {
                return;
            }
            int state = frame.getExtendedState();
            if ((state & Frame.ICONIFIED) != 0) {
                frame.setExtendedState(state & ~Frame.ICONIFIED);
            }
            frame.setVisible(true);
            frame.toFront();
        } catch (Exception e) {
            if (LOG.isDebugEnabled()) {
                LOG.debug("GotoSource: could not raise the window of " + window.getName(), e);
            }
        }
    }
}
