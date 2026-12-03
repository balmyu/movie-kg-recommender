package movies.spring.data.neo4j.importer;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.List;

final class ImdbTsvParser {

    private ImdbTsvParser() {
    }

    static String[] split(String line) {
        return line.split("\\t", -1);
    }

    static String normalizeTitleId(String imdbId) {
        if (isMissing(imdbId)) {
            return null;
        }
        String normalized = imdbId.trim();
        return normalized.startsWith("tt") ? normalized : "tt" + normalized;
    }

    static Integer nullableInteger(String value) {
        return isMissing(value) ? null : Integer.valueOf(value);
    }

    static List<String> commaSeparated(String value) {
        if (isMissing(value)) {
            return List.of();
        }
        return List.of(value.split(","));
    }

    static String firstCharacter(ObjectMapper objectMapper, String value) {
        if (isMissing(value)) {
            return null;
        }
        try {
            JsonNode characters = objectMapper.readTree(value);
            if (characters.isArray() && !characters.isEmpty() && characters.get(0).isTextual()) {
                return characters.get(0).asText();
            }
        }
        catch (JsonProcessingException ignored) {
            // IMDb occasionally changes optional field contents. A bad character label must not abort the import.
        }
        return null;
    }

    static boolean isMissing(String value) {
        return value == null || value.isBlank() || "\\N".equals(value);
    }
}
