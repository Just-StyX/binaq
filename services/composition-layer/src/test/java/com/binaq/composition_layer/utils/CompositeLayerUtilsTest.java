package com.binaq.composition_layer.utils;

import com.binaq.composition_layer.dtos.TenantIdUserIdRoles;
import com.binaq.proto.common.v1.RequestContext;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class CompositeLayerUtilsTest {

    @Test
    void tenantIdUserIdRoles_extractsClaimsAndRolesFromJwt() {
        Jwt jwt = buildJwt(
                "user-999",
                "tenant-abc",
                List.of("INSTRUCTOR", "STUDENT")
        );

        TenantIdUserIdRoles parsed = CompositeLayerUtils.tenantIdUserIdRoles(jwt);

        assertThat(parsed.tenantId()).isEqualTo("tenant-abc");
        assertThat(parsed.userId()).isEqualTo("user-999");
        assertThat(parsed.roles()).containsExactly("INSTRUCTOR", "STUDENT");
    }

    @Test
    void buildContext_fallsBackToDefaultsWhenJwtIsNullOrMissingClaims() {
        RequestContext fromNull = CompositeLayerUtils.buildContext(null);
        assertThat(fromNull.getTenantId()).isEqualTo("11111111-1111-1111-1111-111111111111");
        assertThat(fromNull.getUserId()).isEqualTo("22222222-2222-2222-2222-222222222222");

        Jwt blankClaimsJwt = new Jwt(
                "token",
                Instant.now(),
                Instant.now().plusSeconds(3600),
                Map.of("alg", "none"),
                Map.of("sub", "   ")
        );
        RequestContext fromBlank = CompositeLayerUtils.buildContext(blankClaimsJwt);
        assertThat(fromBlank.getTenantId()).isEqualTo("11111111-1111-1111-1111-111111111111");
        assertThat(fromBlank.getUserId()).isEqualTo("22222222-2222-2222-2222-222222222222");
    }

    @Test
    void detectFileType_classifiesPdfImagesCodeAndOtherExtensionsCaseInsensitively() {
        assertThat(CompositeLayerUtils.detectFileType("Syllabus.PDF")).isEqualTo("PDF");

        assertThat(CompositeLayerUtils.detectFileType("diagram.png")).isEqualTo("IMAGE");
        assertThat(CompositeLayerUtils.detectFileType("photo.JPEG")).isEqualTo("IMAGE");
        assertThat(CompositeLayerUtils.detectFileType("vector.svg")).isEqualTo("IMAGE");
        assertThat(CompositeLayerUtils.detectFileType("banner.webp")).isEqualTo("IMAGE");

        assertThat(CompositeLayerUtils.detectFileType("starter.zip")).isEqualTo("CODE");
        assertThat(CompositeLayerUtils.detectFileType("main.rs")).isEqualTo("CODE");
        assertThat(CompositeLayerUtils.detectFileType("CourseService.java")).isEqualTo("CODE");
        assertThat(CompositeLayerUtils.detectFileType("room_manager.go")).isEqualTo("CODE");
        assertThat(CompositeLayerUtils.detectFileType("component.ts")).isEqualTo("CODE");
        assertThat(CompositeLayerUtils.detectFileType("script.py")).isEqualTo("CODE");

        assertThat(CompositeLayerUtils.detectFileType("notes.txt")).isEqualTo("OTHER");
        assertThat(CompositeLayerUtils.detectFileType("README")).isEqualTo("OTHER");
        assertThat(CompositeLayerUtils.detectFileType("")).isEqualTo("OTHER");
        assertThat(CompositeLayerUtils.detectFileType(null)).isEqualTo("OTHER");
    }

    @Test
    void renderCertificatePdf_generatesValidPdfDocument() throws Exception {
        byte[] pdfBytes = CompositeLayerUtils.renderCertificatePdf(
                "Ada Lovelace",
                "Distributed Systems & Consensus",
                "November 20, 2026",
                "BNQ-12345678-87654321"
        );

        assertThat(pdfBytes).isNotNull().hasSizeGreaterThan(500);
        String header = new String(pdfBytes, 0, 5, StandardCharsets.US_ASCII);
        assertThat(header).isEqualTo("%PDF-");
    }

    private Jwt buildJwt(String subject, String tenantId, List<String> roles) {
        return new Jwt(
                "mock-token",
                Instant.now(),
                Instant.now().plusSeconds(3600),
                Map.of("alg", "none"),
                Map.of(
                        "sub", subject,
                        "tenant_id", tenantId,
                        "realm_access", Map.of("roles", roles)
                )
        );
    }
}

