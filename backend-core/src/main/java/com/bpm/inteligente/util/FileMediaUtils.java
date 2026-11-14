package com.bpm.inteligente.util;

import java.util.Map;
import java.util.Set;

/**
 * Utilidad compartida para resolver extensiones, tipos MIME, categorías de previsualización
 * y tipos de documento compatibles con ONLYOFFICE Document Server.
 */
public final class FileMediaUtils {

    private FileMediaUtils() {}

    public enum PreviewCategory {
        PDF, IMAGE, VIDEO, OFFICE, TEXT, OTHER
    }

    private static final Map<String, String> EXTENSION_TO_MIME = Map.ofEntries(
            Map.entry("pdf", "application/pdf"),
            Map.entry("png", "image/png"),
            Map.entry("jpg", "image/jpeg"),
            Map.entry("jpeg", "image/jpeg"),
            Map.entry("gif", "image/gif"),
            Map.entry("webp", "image/webp"),
            Map.entry("svg", "image/svg+xml"),
            Map.entry("mp4", "video/mp4"),
            Map.entry("webm", "video/webm"),
            Map.entry("mov", "video/quicktime"),
            Map.entry("avi", "video/x-msvideo"),
            Map.entry("docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document"),
            Map.entry("doc", "application/msword"),
            Map.entry("odt", "application/vnd.oasis.opendocument.text"),
            Map.entry("rtf", "application/rtf"),
            Map.entry("txt", "text/plain"),
            Map.entry("csv", "text/csv"),
            Map.entry("xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
            Map.entry("xls", "application/vnd.ms-excel"),
            Map.entry("ods", "application/vnd.oasis.opendocument.spreadsheet"),
            Map.entry("pptx", "application/vnd.openxmlformats-officedocument.presentationml.presentation"),
            Map.entry("ppt", "application/vnd.ms-powerpoint"),
            Map.entry("odp", "application/vnd.oasis.opendocument.presentation")
    );

    private static final Set<String> IMAGE_EXTS = Set.of("png", "jpg", "jpeg", "gif", "webp", "svg");
    private static final Set<String> VIDEO_EXTS = Set.of("mp4", "webm", "mov", "avi");
    private static final Set<String> WORD_EXTS = Set.of("docx", "doc", "odt", "rtf", "txt");
    private static final Set<String> CELL_EXTS = Set.of("xlsx", "xls", "ods", "csv");
    private static final Set<String> SLIDE_EXTS = Set.of("pptx", "ppt", "odp");
    private static final Set<String> UPLOAD_ALLOWED_EXTS = Set.of(
            "pdf", "jpg", "jpeg", "png", "gif", "webp", "svg",
            "mp4", "webm", "mov",
            "docx", "doc", "xlsx", "xls", "pptx", "ppt", "odt", "ods", "odp", "txt", "csv"
    );

    /** Extrae la extensión en minúsculas sin punto (ej. "docx"). */
    public static String getExtension(String filenameOrKey) {
        if (filenameOrKey == null) return "";
        int queryIdx = filenameOrKey.indexOf('?');
        String clean = queryIdx >= 0 ? filenameOrKey.substring(0, queryIdx) : filenameOrKey;
        int dotIdx = clean.lastIndexOf('.');
        if (dotIdx < 0 || dotIdx == clean.length() - 1) return "";
        return clean.substring(dotIdx + 1).toLowerCase();
    }

    /** Resuelve el Content-Type MIME a partir del nombre de archivo o un tipo MIME previo. */
    public static String resolveContentType(String filenameOrKey, String fallbackMime) {
        String ext = getExtension(filenameOrKey);
        if (!ext.isEmpty() && EXTENSION_TO_MIME.containsKey(ext)) {
            return EXTENSION_TO_MIME.get(ext);
        }
        return (fallbackMime != null && !fallbackMime.isBlank()) ? fallbackMime : "application/octet-stream";
    }

    /** Determina si la extensión está permitida para carga en trámites/repositorio. */
    public static boolean isAllowedUploadExtension(String filename) {
        String ext = getExtension(filename);
        return UPLOAD_ALLOWED_EXTS.contains(ext);
    }

    /** Determina el documentType requerido por ONLYOFFICE ("word", "cell", "slide") o null si no aplica. */
    public static String getOnlyOfficeDocumentType(String filename) {
        String ext = getExtension(filename);
        if (WORD_EXTS.contains(ext)) return "word";
        if (CELL_EXTS.contains(ext)) return "cell";
        if (SLIDE_EXTS.contains(ext)) return "slide";
        if ("pdf".equals(ext)) return "pdf";
        return null;
    }

    /** Indica si el documento puede abrirse dentro de ONLYOFFICE Document Server. */
    public static boolean isOnlyOfficeSupported(String filename) {
        return getOnlyOfficeDocumentType(filename) != null;
    }

    /** Clasifica el archivo para el visor modal del frontend. */
    public static PreviewCategory getPreviewCategory(String filename) {
        String ext = getExtension(filename);
        if ("pdf".equals(ext)) return PreviewCategory.PDF;
        if (IMAGE_EXTS.contains(ext)) return PreviewCategory.IMAGE;
        if (VIDEO_EXTS.contains(ext)) return PreviewCategory.VIDEO;
        if (WORD_EXTS.contains(ext) || CELL_EXTS.contains(ext) || SLIDE_EXTS.contains(ext)) {
            return PreviewCategory.OFFICE;
        }
        return PreviewCategory.OTHER;
    }

    /** Calcula el hash SHA-256 hexadecimal para auditoría e inmutabilidad. */
    public static String sha256Hex(byte[] data) {
        try {
            java.security.MessageDigest digest = java.security.MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(data);
            StringBuilder hexString = new StringBuilder(hash.length * 2);
            for (byte b : hash) {
                String hex = Integer.toHexString(0xff & b);
                if (hex.length() == 1) hexString.append('0');
                hexString.append(hex);
            }
            return hexString.toString();
        } catch (Exception ex) {
            throw new RuntimeException("Error al calcular hash SHA-256", ex);
        }
    }
}
