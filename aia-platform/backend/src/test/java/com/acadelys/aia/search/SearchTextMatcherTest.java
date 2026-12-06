package com.acadelys.aia.search;

import static org.assertj.core.api.Assertions.assertThat;

import com.acadelys.aia.search.application.SearchTextMatcher;
import com.acadelys.aia.search.application.SearchTextMatcher.Field;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Tokenisation and relevance scoring for the global search surface
 * (roadmap gap B2, full-text matching).
 */
class SearchTextMatcherTest {

    private static final Field TITLE = new Field("Java Backend Engineer", 3);
    private static final Field BODY = new Field("Senior role, distributed systems", 1);

    @Test
    void tokenizeSplitsOnPunctuationAndLowercases() {
        assertThat(SearchTextMatcher.tokenize("Java, senior!")).containsExactly("java", "senior");
        assertThat(SearchTextMatcher.tokenize("  Backend   ENGINEER  ")).containsExactly("backend", "engineer");
    }

    @Test
    void tokenizeOfBlankOrNullIsEmpty() {
        assertThat(SearchTextMatcher.tokenize(null)).isEmpty();
        assertThat(SearchTextMatcher.tokenize("   ")).isEmpty();
        assertThat(SearchTextMatcher.tokenize("!@#$%")).isEmpty();
    }

    @Test
    void tokenizeCapsTheNumberOfTokens() {
        List<String> tokens = SearchTextMatcher.tokenize("a b c d e f g h");

        assertThat(tokens).hasSize(SearchTextMatcher.MAX_TOKENS);
        assertThat(tokens).containsExactly("a", "b", "c", "d", "e");
    }

    @Test
    void everyTokenMustMatchForARecordToScore() {
        List<String> both = SearchTextMatcher.tokenize("java senior");
        List<String> absent = SearchTextMatcher.tokenize("java cobol");

        assertThat(SearchTextMatcher.score(both, TITLE, BODY)).isPositive();
        // "cobol" appears in neither field, so the whole record is rejected.
        assertThat(SearchTextMatcher.score(absent, TITLE, BODY)).isZero();
    }

    @Test
    void exactFieldMatchOutranksSubstringMatch() {
        List<String> token = SearchTextMatcher.tokenize("backend");
        int substring = SearchTextMatcher.score(token, new Field("core backend team", 1));
        int wordPrefix = SearchTextMatcher.score(token, new Field("Backend Engineer", 1));

        assertThat(wordPrefix).isGreaterThan(substring);
    }

    @Test
    void moreImportantFieldsContributeMoreToTheScore() {
        List<String> token = SearchTextMatcher.tokenize("java");
        int inTitle = SearchTextMatcher.score(token, TITLE, BODY);
        int inBody = SearchTextMatcher.score(token, new Field("unrelated", 3), BODY);

        assertThat(inTitle).isGreaterThan(inBody);
    }

    @Test
    void matchingIsCaseInsensitiveOnBothSides() {
        assertThat(SearchTextMatcher.score(SearchTextMatcher.tokenize("JAVA"), TITLE)).isPositive();
        assertThat(SearchTextMatcher.score(SearchTextMatcher.tokenize("java"),
                new Field("JAVA ENGINEER", 1))).isPositive();
    }

    @Test
    void blankQueryOrNoFieldsScoresZero() {
        assertThat(SearchTextMatcher.score(List.of(), TITLE)).isZero();
        assertThat(SearchTextMatcher.score(SearchTextMatcher.tokenize("java"))).isZero();
    }

    @Test
    void nullFieldTextIsTreatedAsAbsent() {
        assertThat(SearchTextMatcher.score(SearchTextMatcher.tokenize("java"),
                new Field(null, 3), TITLE)).isPositive();
    }

    @Test
    void likePatternEscapesWildcardsAndIsCaseFolded() {
        assertThat(SearchTextMatcher.likePattern("Java")).isEqualTo("%java%");
        assertThat(SearchTextMatcher.likePattern("100_%")).isEqualTo("%100\\_\\%%");
        assertThat(SearchTextMatcher.likePattern("a\\b")).isEqualTo("%a\\\\b%");
    }
}
