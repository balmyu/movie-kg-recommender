package movies.spring.data.neo4j.movies;

import java.util.List;

public record MovieGraphDto(List<GraphNodeDto> nodes, List<GraphLinkDto> links) {
}
