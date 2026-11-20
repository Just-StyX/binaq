package com.binaq.composition_layer.utils;

import com.binaq.composition_layer.dtos.TenantIdUserIdRoles;
import com.binaq.proto.common.v1.RequestContext;
import org.openpdf.text.Document;
import org.openpdf.text.DocumentException;
import org.openpdf.text.Element;
import org.openpdf.text.Font;
import org.openpdf.text.PageSize;
import org.openpdf.text.Paragraph;
import org.openpdf.text.Rectangle;
import org.openpdf.text.pdf.PdfContentByte;
import org.openpdf.text.pdf.PdfWriter;
import org.springframework.security.oauth2.jwt.Jwt;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public final class CompositeLayerUtils {

    private static final String DEFAULT_TENANT_ID = "11111111-1111-1111-1111-111111111111";
    private static final String DEFAULT_USER_ID = "22222222-2222-2222-2222-222222222222";

    private static final Color INDIGO_600 = new Color(79, 70, 229);
    private static final Color EMERALD_500 = new Color(16, 185, 129);
    private static final Color EMERALD_600 = new Color(5, 150, 105);
    private static final Color SLATE_900 = new Color(15, 23, 42);
    private static final Color SLATE_500 = new Color(100, 116, 139);

    private static final Set<String> IMAGE_EXTENSIONS = Set.of("png", "jpg", "jpeg", "svg", "webp");
    private static final Set<String> CODE_EXTENSIONS = Set.of("zip", "rs", "java", "go", "ts", "py");

    private CompositeLayerUtils() {
        // Utility class
    }

    public static TenantIdUserIdRoles tenantIdUserIdRoles(Jwt jwt) {
        return new TenantIdUserIdRoles(
                resolveTenantId(jwt),
                resolveUserId(jwt),
                extractRealmRoles(jwt)
        );
    }

    public static RequestContext buildContext(Jwt jwt) {
        return RequestContext.newBuilder()
                .setTenantId(resolveTenantId(jwt))
                .setUserId(resolveUserId(jwt))
                .build();
    }

    public static String resolveTenantId(Jwt jwt) {
        if (jwt != null) {
            String claim = jwt.getClaimAsString("tenant_id");
            if (claim != null && !claim.isBlank()) {
                return claim;
            }
        }
        return DEFAULT_TENANT_ID;
    }

    public static String resolveUserId(Jwt jwt) {
        if (jwt != null && jwt.getSubject() != null && !jwt.getSubject().isBlank()) {
            return jwt.getSubject();
        }
        return DEFAULT_USER_ID;
    }

    public static List<String> extractRealmRoles(Jwt jwt) {
        if (jwt == null) {
            return List.of();
        }
        Map<String, Object> realmAccess = jwt.getClaimAsMap("realm_access");
        if (realmAccess != null && realmAccess.get("roles") instanceof List<?> rawRoles) {
            return rawRoles.stream()
                    .map(Object::toString)
                    .toList();
        }
        return List.of();
    }

    public static byte[] renderCertificatePdf(
            String learnerName,
            String courseTitle,
            String issuedDate,
            String verificationCode) throws DocumentException, IOException {

        Rectangle pageSize = PageSize.A4.rotate();

        try (ByteArrayOutputStream out = new ByteArrayOutputStream();
             Document document = new Document(pageSize, 50, 50, 50, 50)) {

            PdfWriter writer = PdfWriter.getInstance(document, out);
            document.open();

            drawCertificateBorders(writer.getDirectContent(), pageSize);

            Font brandFont = new Font(Font.HELVETICA, 14, Font.BOLD, INDIGO_600);
            Font titleFont = new Font(Font.HELVETICA, 32, Font.BOLD, SLATE_900);
            Font subtitleFont = new Font(Font.HELVETICA, 13, Font.NORMAL, SLATE_500);
            Font nameFont = new Font(Font.TIMES_ROMAN, 30, Font.BOLDITALIC, SLATE_900);
            Font courseFont = new Font(Font.HELVETICA, 20, Font.BOLD, EMERALD_600);
            Font metaFont = new Font(Font.HELVETICA, 10, Font.NORMAL, SLATE_500);

            addCenteredParagraph(document, "BINAQ LEARNING PLATFORM", brandFont, 25f);
            addCenteredParagraph(document, "Certificate of Completion", titleFont, 12f);
            addCenteredParagraph(document, "This certifies that", subtitleFont, 28f);
            addCenteredParagraph(document, learnerName, nameFont, 10f);
            addCenteredParagraph(document, "has successfully completed all lessons and assessments for", subtitleFont, 18f);
            addCenteredParagraph(document, courseTitle, courseFont, 12f);
            addCenteredParagraph(
                    document,
                    "Issued on " + issuedDate + "   •   Credential ID: " + verificationCode,
                    metaFont,
                    48f
            );

            document.close();
            return out.toByteArray();
        }
    }

    private static void drawCertificateBorders(PdfContentByte canvas, Rectangle pageSize) {
        drawBorderBox(canvas, pageSize, 24f, 3f, INDIGO_600);
        drawBorderBox(canvas, pageSize, 32f, 1f, EMERALD_500);
    }

    private static void drawBorderBox(
            PdfContentByte canvas,
            Rectangle pageSize,
            float inset,
            float borderWidth,
            Color color) {

        Rectangle border = new Rectangle(
                inset,
                inset,
                pageSize.getWidth() - inset,
                pageSize.getHeight() - inset
        );
        border.setBorder(Rectangle.BOX);
        border.setBorderWidth(borderWidth);
        border.setBorderColor(color);
        canvas.rectangle(border);
    }

    private static void addCenteredParagraph(
            Document document,
            String text,
            Font font,
            float spacingBefore) throws DocumentException {

        Paragraph paragraph = new Paragraph(text, font);
        paragraph.setAlignment(Element.ALIGN_CENTER);
        paragraph.setSpacingBefore(spacingBefore);
        document.add(paragraph);
    }

    public static String detectFileType(String filename) {
        if (filename == null || filename.isBlank()) {
            return "OTHER";
        }
        int dotIndex = filename.lastIndexOf('.');
        if (dotIndex < 0 || dotIndex == filename.length() - 1) {
            return "OTHER";
        }
        String ext = filename.substring(dotIndex + 1).toLowerCase(Locale.ROOT);
        if ("pdf".equals(ext)) {
            return "PDF";
        }
        if (IMAGE_EXTENSIONS.contains(ext)) {
            return "IMAGE";
        }
        if (CODE_EXTENSIONS.contains(ext)) {
            return "CODE";
        }
        return "OTHER";
    }
}
