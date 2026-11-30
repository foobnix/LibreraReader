package com.foobnix.hypen;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.TreeMap;


/*
 * Copyright 2015 Mathew Kurian
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 * ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
 *
 * DefaultHyphenator.java
 * @author Mathew Kurian
 *
 * From TextJustify-Android Library v2.0
 * https://github.com/bluejamesbond/TextJustify-Android
 *
 * Please report any issues
 * https://github.com/bluejamesbond/TextJustify-Android/issues
 *
 * Date: 1/27/15 3:35 AM
 */

/*
 * @file   DefaultHyphenator.java
 * @author Murilo Andrade
 * @date   2014-10-20
 */

/*
 * Several performance and memory optimizations
 *
 * @author Martin Fietz
 * @date   2015-09-06
 */

public class DefaultHyphenator {

    public final HyphenPattern pattern;
    private final boolean isErrorPattern;
    private final int leftMin;
    private final int rightMin;

    /*
     * The patterns as a trie, flattened into arrays: German alone has some 37 000 patterns and
     * 58 000 trie nodes, which as objects with a map each would take ten MB or so. Node 0 is the
     * root; the children of node n are the nodes childStart[n] .. childEnd[n] - 1, sorted by their
     * key, so a child is found by binary search. points[n] holds the break values of the pattern
     * ending at node n, null if none ends there.
     */
    private char[] key;
    private int[] childStart;
    private int[] childEnd;
    private byte[][] points;

    /**
     * @throws IllegalStateException when the patterns cannot be read
     */
    public DefaultHyphenator(HyphenPattern pattern) {
        this.pattern = pattern;
        this.isErrorPattern = pattern == HyphenPattern.error;
        this.leftMin = pattern.leftMin;
        this.rightMin = pattern.rightMin;
        List<String> patterns = Collections.emptyList();
        if (!isErrorPattern) {
            try {
                patterns = pattern.patterns();
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        }
        build(patterns);
    }

    /** A trie node while the trie is being built. */
    private static final class Building {
        final char key;
        TreeMap<Character, Building> kids;
        byte[] points;

        Building(char key) {
            this.key = key;
        }
    }

    private void build(List<String> patterns) {
        final Building root = new Building('\0');
        for (String p : patterns) {
            int letters = 0;
            for (int c = 0; c < p.length(); c++) {
                if (!isDigit(p.charAt(c))) {
                    letters++;
                }
            }
            final byte[] values = new byte[letters + 1];
            Building node = root;
            int at = 0;
            for (int c = 0; c < p.length(); c++) {
                char ch = p.charAt(c);
                if (isDigit(ch)) {
                    values[at] = (byte) (ch - '0');
                    continue;
                }
                // TeX marks a word's edge with '.', the word is padded with '_' here
                if (ch == '.') {
                    ch = '_';
                }
                if (node.kids == null) {
                    node.kids = new TreeMap<>();
                }
                Building next = node.kids.get(ch);
                if (next == null) {
                    next = new Building(ch);
                    node.kids.put(ch, next);
                }
                node = next;
                at++;
            }
            node.points = values;
        }

        final List<Building> order = new ArrayList<>();
        order.add(root);
        final List<int[]> ranges = new ArrayList<>();
        for (int n = 0; n < order.size(); n++) {
            final Building b = order.get(n);
            final int start = order.size();
            if (b.kids != null) {
                order.addAll(b.kids.values());
            }
            ranges.add(new int[]{start, order.size()});
        }
        final int size = order.size();
        key = new char[size];
        childStart = new int[size];
        childEnd = new int[size];
        points = new byte[size][];
        for (int n = 0; n < size; n++) {
            final Building b = order.get(n);
            key[n] = b.key;
            childStart[n] = ranges.get(n)[0];
            childEnd[n] = ranges.get(n)[1];
            points[n] = b.points;
        }
    }

    private static boolean isDigit(char ch) {
        return ch >= '0' && ch <= '9';
    }

    private int child(int node, char ch) {
        int lo = childStart[node];
        int hi = childEnd[node] - 1;
        while (lo <= hi) {
            final int mid = (lo + hi) >>> 1;
            final char k = key[mid];
            if (k < ch) {
                lo = mid + 1;
            } else if (k > ch) {
                hi = mid - 1;
            } else {
                return mid;
            }
        }
        return -1;
    }

    /**
     * The break values of {@code "_" + word + "_"}: a break may go before padded character i when
     * values[i] is odd.
     */
    private byte[] values(String padded) {
        final int length = padded.length();
        // Lower-cased one char at a time: String.toLowerCase may change the length (U+0130)
        final char[] lower = new char[length];
        for (int i = 0; i < length; i++) {
            lower[i] = Character.toLowerCase(padded.charAt(i));
        }
        final byte[] values = new byte[length + 1];
        for (int i = 0; i < length; i++) {
            int node = 0;
            for (int j = i; j < length; j++) {
                node = child(node, lower[j]);
                if (node < 0) {
                    break;
                }
                final byte[] p = points[node];
                if (p != null) {
                    for (int k = 0; k < p.length; k++) {
                        if (values[i + k] < p[k]) {
                            values[i + k] = p[k];
                        }
                    }
                }
            }
        }
        return values;
    }

    /** A char that belongs to the one before it: a combining mark, or a joiner. */
    static boolean isMarkOrJoiner(char ch) {
        switch (Character.getType(ch)) {
            case Character.NON_SPACING_MARK:
            case Character.COMBINING_SPACING_MARK:
            case Character.ENCLOSING_MARK:
                return true;
            default:
                return ch == '\u200C' || ch == '\u200D';
        }
    }

    /**
     * Whether a word may break before padded char i. Never before a mark or a joiner: the patterns
     * of Indic scripts do not ask for that, and a Latin pattern meeting decomposed text (e + U+0301)
     * must not part the accent from its letter.
     */
    private boolean breaksAt(String padded, byte[] values, int i) {
        return i > leftMin && i < padded.length() - rightMin && (values[i] & 1) != 0
                && !isMarkOrJoiner(padded.charAt(i));
    }

    public List<String> hyphenate(String word) {
        final List<String> result = new ArrayList<>();
        if (isErrorPattern) {
            result.add(word);
            return result;
        }
        final String padded = "_" + word + "_";
        final int length = padded.length();
        final byte[] values = values(padded);
        int start = 1;
        for (int i = 1; i < length - 1; i++) {
            if (breaksAt(padded, values, i)) {
                result.add(padded.substring(start, i));
                start = i;
            }
        }
        if (start < length - 1) {
            result.add(padded.substring(start, length - 1));
        }
        return result;
    }

    public void hyphenate(String word, StringBuilder result, String shy) {
        if (isErrorPattern) {
            result.append(word);
            return;
        }
        final String padded = "_" + word + "_";
        final int length = padded.length();
        final byte[] values = values(padded);
        int start = 1;
        for (int i = 1; i < length - 1; i++) {
            if (breaksAt(padded, values, i)) {
                result.append(padded, start, i);
                result.append(shy);
                start = i;
            }
        }
        if (start < length - 1) {
            result.append(padded, start, length - 1);
        }
    }

    /**
     * The pattern handling is an adaptation of Bram Steins hypher.js-Project:
     * https://github.com/bramstein/Hypher
     * <p>
     * Code from this project belongs to the following license: Copyright (c) 2011,
     * Bram Stein All rights reserved.
     * <p>
     * Redistribution and use in source and binary forms, with or without
     * modification, are permitted provided that the following conditions are met:
     * 1. Redistributions of source code must retain the above copyright notice,
     * this list of conditions and the following disclaimer. 2. Redistributions in
     * binary form must reproduce the above copyright notice, this list of
     * conditions and the following disclaimer in the documentation and/or other
     * materials provided with the distribution. 3. The name of the author may not
     * be used to endorse or promote products derived from this software without
     * specific prior written permission.
     * <p>
     * THIS SOFTWARE IS PROVIDED BY THE AUTHOR "AS IS" AND ANY EXPRESS OR IMPLIED
     * WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE IMPLIED WARRANTIES OF
     * MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE ARE DISCLAIMED. IN NO
     * EVENT SHALL THE COPYRIGHT OWNER OR CONTRIBUTORS BE LIABLE FOR ANY DIRECT,
     * INDIRECT, INCIDENTAL, SPECIAL, EXEMPLARY, OR CONSEQUENTIAL DAMAGES
     * (INCLUDING, BUT NOT LIMITED TO, PROCUREMENT OF SUBSTITUTE GOODS OR SERVICES;
     * LOSS OF USE, DATA, OR PROFITS; OR BUSINESS INTERRUPTION) HOWEVER CAUSED AND
     * ON ANY THEORY OF LIABILITY, WHETHER IN CONTRACT, STRICT LIABILITY, OR TORT
     * (INCLUDING NEGLIGENCE OR OTHERWISE) ARISING IN ANY WAY OUT OF THE USE OF THIS
     * SOFTWARE, EVEN IF ADVISED OF THE POSSIBILITY OF SUCH DAMAGE.
     */

}
