package com.acadelys.aia.search.application;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Application-layer full-text matching for the global search surface
 * (roadmap gap B2).
 *
 * <p>Turns a free-text query into tokens and scores a candidate record against
 * them. Matching is <em>conjunctive</em>: a record only counts as a hit when
 * every token appears in at least one candidate field. This is what makes a
 * multi-word query such as {@code "java senior"} mean "both terms", instead of
 * the literal substring {@code "java senior"} that a single {@code LIKE}
 * pattern would require.</p>
 *
 * <p>Scoring stays deliberately simple and deterministic so that ranking is
 * explainable: an exact field match outranks a field prefix, which outranks a
 * word-boundary prefix, which outranks a plain substring; every comparison is
 * then weighted by field importance, so a title counts for more than a
 * description.</p>
 *
 * <p>The matching runs in the application layer rather than as a database
 * {@code FULLTEXT} index, so the same semantics hold on MySQL (production) and
 * on the H2 database used by the test profile, and no dialect-specific DDL is
 * needed. A dedicated engine (MySQL {@code FULLTEXT}, OpenSearch) remains the
 * right answer once the corpus outgrows in-memory ranking.</p>
 */
public final class SearchTextMatcher {

    /** Maximum number of tokens honoured; surplus terms are ignored. */
    public static final int MAX_TOKENS = 5;

    private static final int EXACT = 100;
    private static final int FIELD_PREFIX = 80;
    private static final int WORD_PREFIX = 60;
    private static final int CONTAINS = 30;

    private SearchTextMatcher() {
    }

    /**
     * One comparable field, pre-lowercased, with the weight its matches carry.
     * A {@code null} text is treated as absent.
     */
    public record Field(String text, int weight) {

        public Field {
            text = text == null ? "" : text.toLowerCase(Locale.ROOT);
        }
    }

    /**
     * Splits a query into lowercase alphanumeric tokens, at most
     * {@value #MAX_TOKENS}. Punctuation and symbols act as separators, so
     * {@code "java, senior!"} yields {@code [java, senior]}.
     */
    public static List<String> tokenize(String query) {
        if (query == null || query.isBlank()) {
            return List.of();
        }
        List<String> tokens = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (int i = 0; i < query.length(); i++) {
            char c = query.charAt(i);
            if (Character.isLetterOrDigit(c)) {
                current.append(Character.toLowerCase(c));
            } else if (current.length() > 0) {
                tokens.add(current.toString());
                current.setLength(0);
                if (tokens.size() == MAX_TOKENS) {
                    return List.copyOf(tokens);
                }
            }
        }
        if (current.length() > 0) {
            tokens.add(current.toString());
        }
        return List.copyOf(tokens);
    }

    /**
     * Relevance of one record for a token list: {@code 0} when any token is
     * missing (so the caller can treat zero as "not a match"), otherwise the
     * sum of each token's best weighted score across the supplied fields.
     */
    public static int score(List<String> tokens, Field... fields) {
        if (tokens.isEmpty() || fields.length == 0) {
            return 0;
        }
        int total = 0;
        for (String token : tokens) {
            int best = 0;
            for (Field field : fields) {
                best = Math.max(best, field.weight() * quality(field.text(), token));
            }
            if (best == 0) {
                return 0;
            }
            total += best;
        }
        return total;
    }

    /**
     * Converts a search term into a lowercase, LIKE-escaped
     * {@code %pattern%}. Wildcards are always escaped, so a user typing
     * {@code %} or {@code _} searches for those literal characters.
     */
    public static String likePattern(String search) {
        String escaped = search.trim().toLowerCase(Locale.ROOT)
                .replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
        return "%" + escaped + "%";
    }

    /** Match quality of one token inside one already-lowercased field. */
    private static int quality(String haystack, String token) {
        if (haystack.isEmpty() || token.isEmpty()) {
            return 0;
        }
        if (haystack.equals(token)) {
            return EXACT;
        }
        if (haystack.startsWith(token)) {
            return FIELD_PREFIX;
        }
        if (containsWordStartingWith(haystack, token)) {
            return WORD_PREFIX;
        }
        if (haystack.contains(token)) {
            return CONTAINS;
        }
        return 0;
    }

    /** True when {@code token} starts a word inside {@code haystack}. */
    private static boolean containsWordStartingWith(String haystack, String token) {
        int from = 0;
        while (true) {
            int at = haystack.indexOf(token, from);
            if (at < 0) {
                return false;
            }
            boolean atBoundary = at == 0 || !Character.isLetterOrDigit(haystack.charAt(at - 1));
            if (atBoundary) {
                return true;
            }
            from = at + 1;
        }
    }
}
