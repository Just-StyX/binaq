package com.binaq.composition_layer.dtos;

import com.binaq.proto.lms.v1.ListEnrollmentsResponse;
import com.binaq.proto.lxp.v1.FeedResponse;

public record DashboardPayload(
        ListEnrollmentsResponse mandatoryCourses,
        FeedResponse recommendedDiscovery
) {}
