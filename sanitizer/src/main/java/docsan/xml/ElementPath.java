package docsan.xml;

import javax.xml.namespace.QName;
import java.util.ArrayList;
import java.util.List;

/**
 * The open elements at a point of an XML part, outermost first, as expanded names, with the namespace scope there.
 * Visitors get the live path; it changes as the scan moves on, so keep {@link #snapshot()} if it is needed later.
 */
public final class ElementPath {
    private final ArrayList<QName> names = new ArrayList<>();
    private final Namespaces namespaces;

    ElementPath(Namespaces namespaces) {
        this.namespaces = namespaces;
    }

    public int depth() {
        return names.size();
    }

    /** The element at depth {@code i}; 0 is the root. */
    public QName get(int i) {
        return names.get(i);
    }

    /** The innermost open element, or null outside the root. */
    public QName last() {
        return names.isEmpty() ? null : names.get(names.size() - 1);
    }

    /** The element enclosing {@link #last()}, or null. */
    public QName parent() {
        return names.size() < 2 ? null : names.get(names.size() - 2);
    }

    /** The namespace scope at this point. */
    public Namespaces namespaces() {
        return namespaces;
    }

    /** A copy of the names, outermost first. */
    public List<QName> snapshot() {
        return List.copyOf(names);
    }

    void push(QName name) {
        names.add(name);
    }

    void pop() {
        names.remove(names.size() - 1);
    }
}
