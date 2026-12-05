package docsan.core;

import java.util.Arrays;

/**
 * Where an archive member lies: the central-directory indexes from the input down (M2-2). The input itself is
 * {@link #ROOT}; member 3 of the input is {@code [3]}; member 1 of the archive that is member 3 is {@code [3, 1]}.
 * Pass 1 keys what it finds about a member by its path in the input, pass 3 by its path in the output; the archive
 * handler links the two. Holds positions only, never names. Immutable.
 */
public final class MemberPath {
    public static final MemberPath ROOT = new MemberPath(new int[0]);

    private final int[] indexes;

    private MemberPath(int[] indexes) {
        this.indexes = indexes;
    }

    /** The path of member {@code index} of the archive at this path. */
    public MemberPath child(int index) {
        if (index < 0) {
            throw new IllegalArgumentException("negative index");
        }
        int[] c = Arrays.copyOf(indexes, indexes.length + 1);
        c[indexes.length] = index;
        return new MemberPath(c);
    }

    /** A path from its indexes, outermost first. */
    public static MemberPath of(int... indexes) {
        MemberPath p = ROOT;
        for (int i : indexes) {
            p = p.child(i);
        }
        return p;
    }

    /** The path of the archive this member lies in. */
    public MemberPath parent() {
        if (indexes.length == 0) {
            throw new IllegalStateException("the root has no parent");
        }
        return new MemberPath(Arrays.copyOf(indexes, indexes.length - 1));
    }

    /** The member's own index in its archive. */
    public int last() {
        if (indexes.length == 0) {
            throw new IllegalStateException("the root has no index");
        }
        return indexes[indexes.length - 1];
    }

    public boolean isRoot() {
        return indexes.length == 0;
    }

    /** Containers between the input and this member: 0 for the input, 1 for a member of the input. */
    public int depth() {
        return indexes.length;
    }

    /** Whether {@code other} is this path or lies below it. */
    public boolean contains(MemberPath other) {
        return other.indexes.length >= indexes.length
                && Arrays.equals(indexes, 0, indexes.length, other.indexes, 0, indexes.length);
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof MemberPath p && Arrays.equals(indexes, p.indexes);
    }

    @Override
    public int hashCode() {
        return Arrays.hashCode(indexes);
    }

    @Override
    public String toString() {
        return Arrays.toString(indexes);
    }
}
