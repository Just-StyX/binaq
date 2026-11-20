package com.binaq.composition_layer.dtos;

import com.binaq.proto.lxp.v1.LearningItem;

import java.util.List;

public record LearningItemDto(
        String itemId,
        String title,
        String sourceType,
        String externalUrl,
        String lmsCourseId,
        String mediaId,
        List<String> skillTags,
        double relevanceScore
) {
    public static LearningItemDto fromProto(LearningItem proto) {
        return new LearningItemDto(
                proto.getId(),
                proto.getTitle(),
                proto.getSourceType(),
                proto.getExternalUrl(),
                proto.getLmsCourseId(),
                proto.getMediaId(),
                proto.getSkillTagsList(),
                proto.getRelevanceScore()
        );
    }
}
