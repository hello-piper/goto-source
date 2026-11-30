package com.piper.gotosource;

import com.intellij.icons.AllIcons;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.popup.JBPopupFactory;
import com.intellij.openapi.ui.popup.ListPopup;
import com.intellij.openapi.ui.popup.PopupStep;
import com.intellij.openapi.ui.popup.util.BaseListPopupStep;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiMethod;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.Icon;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The "choose implementation" list, grouped by window.
 * <p>
 * The grouping is flat rather than a tree: a window name is a non-selectable header and its
 * implementations are indented below it. Up and down skip the headers, so Enter always jumps,
 * which is what a chooser is for. A tree would hide the entries behind an extra expand step and
 * lose the platform's type-ahead filtering.
 * <p>
 * The platform's own {@code NavigationUtil.getPsiElementPopup} cannot be used here: it renders a
 * flat list, with no way to insert a row that belongs to no element.
 */
final class ImplementationChooser {

    static final String IMPLEMENTATION_TITLE = "Choose Implementation";

    static final String DECLARATION_TITLE = "Choose Declaration";

    /** Muted colour for the secondary parts of a row, matching the platform's grey. */
    private static final String MUTED = "#8a8f98";

    /** Indentation of an implementation under its window header, in HTML non-breaking spaces. */
    private static final String INDENT = "&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;";

    private ImplementationChooser() {
    }

    static void show(@NotNull Project context, @NotNull List<ImplementationFinder.Group> groups,
                     @NotNull String title) {
        List<Row> rows = new ArrayList<Row>();
        Map<String, Integer> nameCounts = countProjectNames(groups);
        for (ImplementationFinder.Group group : groups) {
            rows.add(Row.header(headerLabel(context, group.project, nameCounts)));
            for (PsiElement element : group.elements) {
                rows.add(Row.element(element));
            }
        }
        // Defensive: every group contributes at least one element by construction.
        if (rows.size() <= groups.size()) {
            return;
        }
        BaseListPopupStep<Row> step = new BaseListPopupStep<Row>(title, rows) {
            @Override
            public String getTextFor(Row value) {
                if (value.element == null) {
                    return "<html>" + value.header + "</html>";
                }
                return "<html>" + INDENT + escape(displayName(value.element))
                        + moduleHint(value.element) + "</html>";
            }

            @Override
            public Icon getIconFor(Row value) {
                if (value.element == null) {
                    return AllIcons.Nodes.Project;
                }
                return value.element.getIcon(0);
            }

            @Override
            public boolean isSelectable(Row value) {
                return value.element != null;
            }

            @Override
            public PopupStep<?> onChosen(Row selectedValue, boolean finalChoice) {
                // Headers are filtered out by isSelectable, so a chosen row always has an element.
                if (selectedValue.element != null) {
                    Navigator.navigate(context, selectedValue.element);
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
    private static String headerLabel(Project context, Project project, Map<String, Integer> nameCounts) {
        StringBuilder label = new StringBuilder("<b>").append(escape(project.getName())).append("</b>");
        Integer count = nameCounts.get(project.getName());
        if (count != null && count > 1) {
            String basePath = project.getBasePath();
            if (basePath != null && !basePath.isEmpty()) {
                label.append(" <font color=\"").append(MUTED).append("\">")
                        .append(escape(basePath)).append("</font>");
            }
        }
        String note = OpenProjects.isCurrent(context, project) ? "this window" : null;
        if (note != null) {
            label.append(" <font color=\"").append(MUTED).append("\">(")
                    .append(note).append(")</font>");
        }
        return label.toString();
    }

    private static Map<String, Integer> countProjectNames(List<ImplementationFinder.Group> groups) {
        Map<String, Integer> counts = new HashMap<String, Integer>();
        for (ImplementationFinder.Group group : groups) {
            String name = group.project.getName();
            Integer previous = counts.get(name);
            counts.put(name, previous == null ? 1 : previous + 1);
        }
        return counts;
    }

    /**
     * One line of the list: {@code Class#method(String)} for a method, the qualified name for a
     * class. The erased parameter list is reused from the matcher so the row shows exactly the
     * signature that was matched.
     */
    private static String displayName(PsiElement element) {
        if (element instanceof PsiMethod) {
            PsiMethod method = (PsiMethod) element;
            PsiClass owner = method.getContainingClass();
            StringBuilder name = new StringBuilder();
            if (owner != null && !method.isConstructor()) {
                name.append(String.valueOf(owner.getName())).append('.');
            } else if (owner != null) {
                name.append(String.valueOf(owner.getName()));
            }
            name.append(method.getName()).append('(');
            List<String> erased = SignatureMatcher.erasedParameterNames(method);
            for (int i = 0; i < erased.size(); i++) {
                if (i > 0) {
                    name.append(", ");
                }
                name.append(erased.get(i));
            }
            name.append(')');
            return name.toString();
        }
        if (element instanceof PsiClass) {
            PsiClass psiClass = (PsiClass) element;
            String qualifiedName = psiClass.getQualifiedName();
            return qualifiedName != null ? qualifiedName : String.valueOf(psiClass.getName());
        }
        return element.getText();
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
    private static String moduleHint(PsiElement element) {
        PsiFile file = element.getContainingFile();
        if (file == null || file.getVirtualFile() == null) {
            return "";
        }
        String path = file.getVirtualFile().getPath();
        String[] parts = path.split("/");
        String hint = null;
        for (int i = 1; i < parts.length; i++) {
            if ("src".equals(parts[i]) && i >= 1 && !parts[i - 1].isEmpty()) {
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

    private static String escape(@Nullable String text) {
        if (text == null) {
            return "";
        }
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private static final class Row {

        final String header;
        final PsiElement element;

        private Row(String header, PsiElement element) {
            this.header = header;
            this.element = element;
        }

        static Row header(String header) {
            return new Row(header, null);
        }

        static Row element(PsiElement element) {
            return new Row(null, element);
        }
    }
}
