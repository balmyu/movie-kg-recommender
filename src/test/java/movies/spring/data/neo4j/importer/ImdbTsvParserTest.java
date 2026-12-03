package movies.spring.data.neo4j.importer;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ImdbTsvParserTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void parses_imdb_values_without_losing_empty_columns() {
        assertThat(ImdbTsvParser.split("tt0000001\tmovie\t\t136"))
                .containsExactly("tt0000001", "movie", "", "136");
        assertThat(ImdbTsvParser.normalizeTitleId("0111161")).isEqualTo("tt0111161");
        assertThat(ImdbTsvParser.normalizeTitleId("tt0111161")).isEqualTo("tt0111161");
        assertThat(ImdbTsvParser.nullableInteger("\\N")).isNull();
        assertThat(ImdbTsvParser.commaSeparated("nm1,nm2")).containsExactly("nm1", "nm2");
    }

    @Test
    void extracts_the_first_character_from_imdb_json() {
        assertThat(ImdbTsvParser.firstCharacter(objectMapper, "[\"Neo\",\"Thomas Anderson\"]"))
                .isEqualTo("Neo");
        assertThat(ImdbTsvParser.firstCharacter(objectMapper, "\\N")).isNull();
        assertThat(ImdbTsvParser.firstCharacter(objectMapper, "not-json")).isNull();
    }
}
