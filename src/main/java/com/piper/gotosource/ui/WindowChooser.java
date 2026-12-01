package com.piper.gotosource.ui;

import com.intellij.icons.AllIcons;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.popup.JBPopupFactory;
import com.intellij.openapi.ui.popup.ListPopup;
import com.intellij.openapi.ui.popup.PopupStep;
import com.intellij.openapi.ui.popup.util.BaseListPopupStep;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.piper.gotosource.psi.MemberSignatures;
import com.piper.gotosource.search.WindowTargets;
import com.piper.gotosource.workspace.Workspace;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.Icon;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * The "choose target" list, grouped by window.
 * <p>
 * The grouping is flat rather than a tree: a window name is a non-selectable header and its targets
 * are indented below it. Up and down skip the headers, so Enter always jumps, which is what a
 * chooser is for. A tree would hide the entries behind an extra expand step and lose the
 * platform's type-ahead filtering.
 * <p>
 * The platform's own {@code NavigationUtil.getPsiElementPopup} cannot be used here: it renders a
 * flat list, with no way to insert a row that belongs to no element. The row machinery around it —
 * {@link BaseListPopupStep} and {@link JBPopupFactory} — is the platform's, so the look, the
 * keyboard handling and the filtering are the same as everywhere else in the IDE.
 */
public final class WindowChooser {

    public static final String IMPLEMENTATION_TITLE = "Choose Implementation";

    public static final String DECLARATION_TITLE = "Choose Declaration";

    /** Muted colour for the secondary parts of a row, matching the platform's grey. */
    private static final String MUTED = "#8a8f98";

    /** Indentation of a target under its window header, in HTML non-breaking spaces. */
    private static final String INDENT = "&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;";

    private WindowChooser() {
    }

    public static void show(@NotNull Project context, @NotNull List<WindowTargets> groups,
                            @NotNull String title, @NotNull final Consumer<PsiElement> onChosen) {
        List<Row> rows = new ArrayList<Row>(groups.size() * 2);
        Map<String, Integer> nameCounts = countWindowNames(groups);
        for (WindowTargets group : groups) {
            rows.add(Row.header(headerLabel(context, group.window(), nameCounts)));
            for (PsiElement target : group.targets()) {
                rows.add(Row.target(target));
            }
        }
        // Defensive: every group contributes at least one target by construction.
        if (rows.size() <= groups.size()) {
            return;
        }
        BaseListPopupStep<Row> step = new BaseListPopupStep<Row>(title, rows) {
            @Override
            public String getTextFor(Row value) {
                if (value.target == null) {
                    return "<html>" + value.header + "</html>";
                }
                return "<html>" + INDENT + escape(MemberSignatures.describe(value.target))
                        + moduleHint(value.target) + "</html>";
            }

            @Override
            public Icon getIconFor(Row value) {
                if (value.target == null) {
                    return AllIcons.Nodes.Project;
                }
                return value.target.getIcon(0);
            }

            @Override
            public boolean isSelectable(Row value) {
                return value.target != null;
            }

            @Override
            public PopupStep<?> onChosen(Row selectedValue, boolean finalChoice) {
                // Headers are filtered out by isSelectable, so a chosen row always has a target.
                if (selectedValue.target != null) {
                    onChosen.accept(selectedValue.target);
                }
                return FINAL_CHOICE;
            }
        };
        ListPopup popup = JBPopupFactory.getInstance().createListPopup(step);
        popup.showCenteredInCurrentWindow(context);
    }

    /**
     * Window header: bold project name, with "(this window)" on the window the shortcut was
     * pressed in. Two windows can legitimately open different checkouts of the same project, so a
     * duplicated name is disambiguated by its path.
     */
    @NotNull
    private static String headerLabel(@NotNull Project context, @NotNull Project window,
                                      @NotNull Map<String, Integer> nameCounts) {
        StringBuilder label = new StringBuilder("<b>").append(escape(window.getName())).append("</b>");
        Integer count = nameCounts.get(window.getName());
        String basePath = window.getBasePath();
        if (count != null && count > 1 && basePath != null && !basePath.isEmpty()) {
            label.append(" <font color=\"").append(MUTED).append("\">")
                    .append(escape(basePath)).append("</font>");
        }
        if (Workspace.isCurrent(context, window)) {
            label.append(" <font color=\"").append(MUTED).append("\">(this window)</font>");
        }
        return label.toString();
    }

    @NotNull
    private static Map<String, Integer> countWindowNames(@NotNull List<WindowTargets> groups) {
        Map<String, Integer> counts = new HashMap<String, Integer>(groups.size() * 2);
        for (WindowTargets group : groups) {
            String name = group.window().getName();
            Integer previous = counts.get(name);
            counts.put(name, previous == null ? 1 : previous + 1);
        }
        return counts;
    }

    /**
     * Muted module hint after the signature: the directory in front of {@code /src/}, which is the
     * module name in every Maven/Gradle layout, or the parent directory when the file is in no
     * such layout.
     * <p>
     * It matters in two cases: a repository with several modules where the same class name exists
     * twice, and a library that is checked out twice — nested inside one window and opened as a
     * window of its own — where the two rows then show the very same module, making it obvious
     * that the choice is about the window, not about a different implementation.
     */
    @NotNull
    private static String moduleHint(@NotNull PsiElement target) {
        PsiFile file = target.getContainingFile();
        if (file == null || file.getVirtualFile() == null) {
            return "";
        }
        String[] parts = file.getVirtualFile().getPath().split("/");
        String hint = null;
        for (int i = 1; i < parts.length; i++) {
            if ("src".equals(parts[i]) && !parts[i - 1].isEmpty()) {
                hint = parts[i - 1];
                break;
            }
        }
        if (hint == null && parts.length >= 2) {
            hint = parts[parts.length - 2];
        }
        if (hint == null || hint.isEmpty()) {
            return "";
        }
        return " <font color=\"" + MUTED + "\">" + escape(hint) + "</font>";
    }

    @NotNull
    private static String escape(@Nullable String text) {
        if (text == null) {
            return "";
        }
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    /** One line of the list: a window header, or a target that can be jumped to. */
    private static final class Row {

        private final String header;
        private final PsiElement target;

        private Row(@Nullable String header, @Nullable PsiElement target) {
            this.header = header;
            this.target = target;
        }

        static Row header(@NotNull String header) {
            return new Row(header, null);
        }

        static Row target(@NotNull PsiElement target) {
            return new Row(null, target);
        }
    }
}
