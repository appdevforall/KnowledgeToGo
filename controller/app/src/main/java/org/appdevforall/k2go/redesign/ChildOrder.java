/*
 * ============================================================================
 * Name        : ChildOrder.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-647. Puts the wanted children in a parent, in order, and moves only the
 *               children that are not at their place. Pure, unit-tested.
 *
 *               A child that stays at its place stays attached, so TalkBack keeps its focus on it
 *               when the install index draws again (every 2 s during a module run).
 * ============================================================================
 */
package org.appdevforall.k2go.redesign;

import java.util.List;

/** K2GO-647: the order of the rows of a screen, with the fewest moves. */
public final class ChildOrder {

    /** The child list of a parent. A ViewGroup in the app, a plain list in a test. */
    public interface Children<T> {
        int size();
        T get(int index);
        /** Does nothing when the child is not in the parent. */
        void remove(T child);
        void add(int index, T child);
        void removeAt(int index);
    }

    private ChildOrder() {
    }

    public static <T> void sync(Children<T> parent, List<T> wanted) {
        for (int i = 0; i < wanted.size(); i++) {
            T child = wanted.get(i);
            if (i < parent.size() && parent.get(i) == child) continue;
            parent.remove(child);
            parent.add(i, child);
        }
        while (parent.size() > wanted.size()) parent.removeAt(parent.size() - 1);
    }
}
