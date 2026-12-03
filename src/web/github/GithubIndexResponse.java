package pt.uc.sd.googol.web.github;

import java.util.List;

public record GithubIndexResponse(String query, List<GithubIndexedFile> files) {
}
