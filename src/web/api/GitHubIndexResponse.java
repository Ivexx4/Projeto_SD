package pt.uc.sd.googol.web.api;

import java.util.List;

public record GitHubIndexResponse(String query, int totalMatches, List<String> indexedUrls) {
}
