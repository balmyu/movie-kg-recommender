package movies.spring.data.neo4j.importer;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class MovieLensCsvParserTest {

    @Test
    void parsesTitlesContainingCommas() {
        assertThat(MovieLensCsvParser.parseLine("1,\"Toy Story, The (1995)\",Adventure|Animation"))
                .containsExactly("1", "Toy Story, The (1995)", "Adventure|Animation");
    }

    @Test
    void parsesEscapedQuotes() {
        assertThat(MovieLensCsvParser.parseLine("1,\"He said \"\"hello\"\"\",tag"))
                .containsExactly("1", "He said \"hello\"", "tag");
    }
}
