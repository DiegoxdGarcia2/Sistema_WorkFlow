package com.bpm.inteligente.service;

import com.mongodb.client.gridfs.model.GridFSFile;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.gridfs.GridFsResource;
import org.springframework.data.mongodb.gridfs.GridFsTemplate;
import org.springframework.stereotype.Service;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Request;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Response;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.model.S3Object;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.GetObjectPresignRequest;
import software.amazon.awssdk.services.s3.presigner.model.PresignedGetObjectRequest;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

@Slf4j
@Service
public class S3StorageService {

    private final S3Client s3Client;
    private final S3Presigner s3Presigner;
    private final ObjectProvider<GridFsTemplate> gridFsTemplateProvider;
    private final ConcurrentHashMap<String, byte[]> memoryFallback = new ConcurrentHashMap<>();

    @Value("${aws.s3.bucket:bucket-bpm-docs-diego}")
    private String bucketName;

    @Value("${aws.s3.region:us-east-2}")
    private String region;

    @Value("${aws.credentials.access-key:}")
    private String accessKey;

    @Autowired
    public S3StorageService(
            S3Client s3Client,
            S3Presigner s3Presigner,
            ObjectProvider<GridFsTemplate> gridFsTemplateProvider) {
        this.s3Client = s3Client;
        this.s3Presigner = s3Presigner;
        this.gridFsTemplateProvider = gridFsTemplateProvider;
    }

    public S3StorageService(S3Client s3Client, S3Presigner s3Presigner) {
        this(s3Client, s3Presigner, null);
    }

    private GridFsTemplate getGridFs() {
        return gridFsTemplateProvider != null ? gridFsTemplateProvider.getIfAvailable() : null;
    }

    private void saveToFallback(String key, byte[] content, String contentType) {
        GridFsTemplate gridFs = getGridFs();
        if (gridFs != null) {
            Query query = Query.query(Criteria.where("filename").is(key));
            gridFs.delete(query);
            gridFs.store(new ByteArrayInputStream(content), key, contentType);
            log.warn("Archivo '{}' guardado en respaldo persistente MongoDB GridFS.", key);
            return;
        }
        Path tempPath = resolveDiskFallbackPath(key);
        try {
            if (tempPath.getParent() != null) {
                Files.createDirectories(tempPath.getParent());
            }
            Files.write(tempPath, content);
        } catch (IOException ioEx) {
            log.debug("No se pudo escribir respaldo en disco para '{}': {}", key, ioEx.getMessage());
        }
        memoryFallback.put(key, content);
    }

    private byte[] loadFromFallback(String key) {
        GridFsTemplate gridFs = getGridFs();
        if (gridFs != null) {
            GridFSFile file = gridFs.findOne(Query.query(Criteria.where("filename").is(key)));
            if (file != null) {
                try {
                    GridFsResource resource = gridFs.getResource(file);
                    return resource.getInputStream().readAllBytes();
                } catch (IOException e) {
                    throw new RuntimeException("Error leyendo archivo desde respaldo GridFS: " + e.getMessage(), e);
                }
            }
        }
        if (memoryFallback.containsKey(key)) {
            return memoryFallback.get(key);
        }
        Path tempPath = resolveDiskFallbackPath(key);
        if (Files.exists(tempPath)) {
            try {
                return Files.readAllBytes(tempPath);
            } catch (IOException e) {
                throw new RuntimeException("Error leyendo archivo desde respaldo local: " + e.getMessage(), e);
            }
        }
        return null;
    }

    public boolean existsInFallback(String key) {
        if (key == null || key.isBlank()) {
            return false;
        }
        GridFsTemplate gridFs = getGridFs();
        if (gridFs != null && gridFs.findOne(Query.query(Criteria.where("filename").is(key))) != null) {
            return true;
        }
        return memoryFallback.containsKey(key) || Files.exists(resolveDiskFallbackPath(key));
    }

    private void deleteFromFallback(String key) {
        GridFsTemplate gridFs = getGridFs();
        if (gridFs != null) {
            try {
                gridFs.delete(Query.query(Criteria.where("filename").is(key)));
            } catch (Exception e) {
                log.debug("No se pudo eliminar '{}' de GridFS: {}", key, e.getMessage());
            }
        }
        memoryFallback.remove(key);
        try {
            Files.deleteIfExists(resolveDiskFallbackPath(key));
        } catch (IOException ignored) {
        }
    }

    public Path resolveSafeLocalPath(Path baseDir, String key) {
        if (key == null || key.isBlank() || key.contains("\0")) {
            throw new IllegalArgumentException("Clave de almacenamiento inválida.");
        }
        String safeRelative = key.replace('\\', '/').replaceAll("^/+", "");
        Path normalizedBase = baseDir.toAbsolutePath().normalize();
        Path resolved = normalizedBase.resolve(safeRelative).normalize();
        if (!resolved.startsWith(normalizedBase)) {
            throw new SecurityException("Ruta de almacenamiento fuera de directorio permitido (Path Traversal bloqueado).");
        }
        return resolved;
    }

    private Path resolveDiskFallbackPath(String key) {
        return resolveSafeLocalPath(Paths.get(System.getProperty("java.io.tmpdir"), "bpm-uploads"), key);
    }

    /**
     * Sube un archivo a S3, con respaldo automático en MongoDB GridFS si S3 falla
     * (p. ej. 403 InvalidAccessKeyId).
     */
    public String uploadFile(String key, byte[] content, String contentType) {
        log.info("Subiendo archivo a S3 con key: {}, bucket: {}", key, bucketName);

        if (isMockMode()) {
            log.info("[MOCK] Guardando archivo localmente para simular S3: {}", key);
            try {
                Path targetPath = resolveSafeLocalPath(Paths.get("uploads"), key);
                if (targetPath.getParent() != null) {
                    Files.createDirectories(targetPath.getParent());
                }
                Files.write(targetPath, content != null ? content : new byte[0]);
            } catch (Exception e) {
                log.error("[MOCK] Error al guardar archivo localmente: {}", e.getMessage(), e);
                throw new RuntimeException("Error al guardar archivo en simulación local: " + e.getMessage(), e);
            }
            return key;
        }

        try {
            PutObjectRequest putObjectRequest = PutObjectRequest.builder()
                    .bucket(bucketName)
                    .key(key)
                    .contentType(contentType)
                    .build();

            s3Client.putObject(putObjectRequest, RequestBody.fromBytes(content));
            log.info("Archivo subido exitosamente a S3: {}", key);
            return key;
        } catch (Exception e) {
            log.warn("AWS S3 no disponible al subir '{}' ({}). Activando respaldo persistente en GridFS.",
                    key, e.getMessage());
            saveToFallback(key, content, contentType);
            return key;
        }
    }

    /**
     * Genera una URL prefirmada para descargar/visualizar el archivo.
     */
    public String generatePresignedUrl(String key) {
        log.info("Generando URL prefirmada para key: {}", key);

        if (isMockMode() || s3Presigner == null) {
            return String.format("https://%s.s3.amazonaws.com/%s?mock-signature=true", bucketName, key);
        }

        try {
            GetObjectPresignRequest getObjectPresignRequest = GetObjectPresignRequest.builder()
                    .signatureDuration(Duration.ofMinutes(15))
                    .getObjectRequest(builder -> builder.bucket(bucketName).key(key).build())
                    .build();

            PresignedGetObjectRequest presignedGetObjectRequest = s3Presigner.presignGetObject(getObjectPresignRequest);
            return presignedGetObjectRequest.url().toString();
        } catch (Exception e) {
            log.warn("No se pudo generar URL prefirmada S3 para '{}': {}", key, e.getMessage());
            return "/api/archivos/download/" + key;
        }
    }

    /**
     * Descarga un archivo desde S3 o desde el respaldo persistente GridFS si S3
     * falla.
     */
    public byte[] downloadFile(String key) {
        log.info("Descargando archivo con key: {}", key);
        if (isMockMode()) {
            try {
                Path targetPath = resolveSafeLocalPath(Paths.get("uploads"), key);
                if (Files.exists(targetPath)) {
                    return Files.readAllBytes(targetPath);
                }
                byte[] fb = loadFromFallback(key);
                if (fb != null) {
                    return fb;
                }
                throw new RuntimeException("Archivo no encontrado en simulación local: " + key);
            } catch (Exception e) {
                throw new RuntimeException("Error al descargar archivo local: " + e.getMessage(), e);
            }
        }

        try {
            GetObjectRequest getObjectRequest = GetObjectRequest.builder()
                    .bucket(bucketName)
                    .key(key)
                    .build();
            return s3Client.getObjectAsBytes(getObjectRequest).asByteArray();
        } catch (Exception s3Ex) {
            byte[] fallbackBytes = loadFromFallback(key);
            if (fallbackBytes != null) {
                log.info("Sirviendo '{}' desde respaldo persistente GridFS tras fallo S3 ({}).", key,
                        s3Ex.getMessage());
                return fallbackBytes;
            }
            log.error("Error al descargar archivo '{}' de S3 ni respaldo GridFS: {}", key, s3Ex.getMessage(), s3Ex);
            throw new RuntimeException("Error al descargar archivo de S3: " + s3Ex.getMessage(), s3Ex);
        }
    }

    /**
     * Verifica si un objeto existe físicamente en S3 o en el respaldo GridFS.
     */
    public boolean objectExists(String key) {
        if (key == null || key.isBlank()) {
            return false;
        }
        if (isMockMode()) {
            return Files.exists(resolveSafeLocalPath(Paths.get("uploads"), key)) || existsInFallback(key);
        }
        if (existsInFallback(key)) {
            return true;
        }
        try {
            s3Client.headObject(HeadObjectRequest.builder()
                    .bucket(bucketName)
                    .key(key)
                    .build());
            return true;
        } catch (NoSuchKeyException e) {
            return false;
        } catch (S3Exception e) {
            if (e.statusCode() == 404) {
                return false;
            }
            if (e.statusCode() == 403) {
                try {
                    s3Client.getObjectAsBytes(GetObjectRequest.builder()
                            .bucket(bucketName)
                            .key(key)
                            .range("bytes=0-0")
                            .build());
                    return true;
                } catch (Exception inner) {
                    return existsInFallback(key);
                }
            }
            log.warn("Error verificando existencia en S3 para key {}: {}", key, e.getMessage());
            return existsInFallback(key);
        } catch (Exception e) {
            log.warn("Error verificando existencia en S3 para key {}: {}", key, e.getMessage());
            return existsInFallback(key);
        }
    }

    public List<String> listObjects(String prefix, int maxKeys) {
        if (isMockMode()) {
            return Collections.emptyList();
        }
        try {
            ListObjectsV2Request.Builder req = ListObjectsV2Request.builder()
                    .bucket(bucketName)
                    .maxKeys(Math.max(1, maxKeys));
            if (prefix != null && !prefix.isBlank()) {
                req.prefix(prefix);
            }
            ListObjectsV2Response res = s3Client.listObjectsV2(req.build());
            return res.contents().stream().map(S3Object::key).toList();
        } catch (Exception e) {
            log.warn("No se pudo listar objetos S3 (prefix={}): {}", prefix, e.getMessage());
            return Collections.emptyList();
        }
    }

    public List<String> listAllObjects(String prefix) {
        if (isMockMode()) {
            return Collections.emptyList();
        }
        try {
            List<String> keys = new java.util.ArrayList<>();
            String continuationToken = null;
            do {
                ListObjectsV2Request.Builder req = ListObjectsV2Request.builder()
                        .bucket(bucketName)
                        .maxKeys(1000);
                if (prefix != null && !prefix.isBlank()) {
                    req.prefix(prefix);
                }
                if (continuationToken != null) {
                    req.continuationToken(continuationToken);
                }
                ListObjectsV2Response res = s3Client.listObjectsV2(req.build());
                res.contents().forEach(obj -> keys.add(obj.key()));
                continuationToken = res.isTruncated() ? res.nextContinuationToken() : null;
            } while (continuationToken != null);
            return keys;
        } catch (Exception e) {
            log.warn("No se pudo listar todos los objetos S3 (prefix={}): {}", prefix, e.getMessage());
            return Collections.emptyList();
        }
    }

    /**
     * Elimina un archivo de S3 y/o de su respaldo GridFS.
     */
    public void deleteFile(String key) {
        log.info("Eliminando archivo con key: {}", key);

        if (isMockMode()) {
            try {
                Path targetPath = resolveSafeLocalPath(Paths.get("uploads"), key);
                Files.deleteIfExists(targetPath);
            } catch (Exception e) {
                log.error("[MOCK] Error al eliminar archivo local: {}", e.getMessage(), e);
            }
            deleteFromFallback(key);
            return;
        }

        try {
            DeleteObjectRequest deleteObjectRequest = DeleteObjectRequest.builder()
                    .bucket(bucketName)
                    .key(key)
                    .build();
            s3Client.deleteObject(deleteObjectRequest);
            log.info("Archivo eliminado exitosamente de S3: {}", key);
        } catch (Exception e) {
            log.warn("No se pudo eliminar '{}' de S3 ({}); limpiando respaldo local/GridFS.", key, e.getMessage());
        } finally {
            deleteFromFallback(key);
        }
    }

    public boolean isS3Writable() {
        if (isMockMode() || s3Client == null) {
            return false;
        }
        try {
            String pingKey = "_test/probe-" + System.currentTimeMillis() + ".txt";
            s3Client.putObject(
                    PutObjectRequest.builder().bucket(bucketName).key(pingKey).contentType("text/plain").build(),
                    RequestBody.fromBytes("ok".getBytes()));
            s3Client.deleteObject(DeleteObjectRequest.builder().bucket(bucketName).key(pingKey).build());
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    public String getBucketName() {
        return bucketName;
    }

    public String getRegion() {
        return region;
    }

    public boolean isMockMode() {
        return accessKey == null || accessKey.trim().isEmpty() || accessKey.equals("mock_access_key");
    }
}
