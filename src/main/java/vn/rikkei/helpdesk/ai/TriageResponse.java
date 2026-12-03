package vn.rikkei.helpdesk.ai;

import java.util.List;

public record TriageResponse(
        String category,
        String priority,
        List<ArticleRef> articles,
        String replyDraft,
        boolean needsReview,
        String model) {

    public record ArticleRef(Long id, String title) {
    }
}
