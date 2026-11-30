package dev.railguard.archiveservice;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.S3Exception;

@Service
class ArchiveObjects {
    private final ArchiveStore store;
    private final ObjectMapper json;
    private final S3Client s3;
    private final String bucket;
    private final String validator;
    private final RestClient http;
    private final boolean createBucket;

    ArchiveObjects(ArchiveStore store, ObjectMapper json, RestClient.Builder http,
                   @Value("${railguard.archive.endpoint:}") String endpoint,
                   @Value("${railguard.archive.bucket:railguard-archives}") String bucket,
                   @Value("${railguard.archive.region:us-east-1}") String region,
                   @Value("${railguard.archive.access:local-development}") String access,
                   @Value("${railguard.archive.secret:local-development-only}") String secret,
                   @Value("${railguard.archive.validator:}") String validator,
                   @Value("${railguard.archive.create-bucket:false}") boolean createBucket) {
        this.store = store;
        this.json = json;
        this.bucket = bucket;
        this.validator = validator;
        this.http = http.build();
        this.createBucket = createBucket;
        var builder = S3Client.builder().region(Region.of(region));
        if (!endpoint.isBlank()) {
            builder.endpointOverride(URI.create(endpoint)).forcePathStyle(true)
                    .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create(access, secret)));
        }
        this.s3 = builder.build();
    }

    synchronized Transfer transfer() throws Exception {
        if (createBucket) ensureBucket();
        ArchiveStore.Batch batch = store.stage();
        if (batch == null) return new Transfer(0, "No eligible rows");

        String archiveKey = "archives/" + batch.id() + ".csv";
        String manifestKey = "archives/" + batch.id() + ".manifest.json";
        String receiptKey = "receipts/" + batch.id() + ".json";
        byte[] bytes = store.content(batch.id()).getBytes(StandardCharsets.UTF_8);
        String digest = sha256(bytes);

        if (!hasValidReceipt(receiptKey, digest, batch, archiveKey)) {
            put(archiveKey, bytes, "text/csv");
            put(manifestKey, json.writeValueAsBytes(Map.of("batchId", batch.id(), "key", archiveKey,
                    "sha256", digest, "rows", batch.rows())), "application/json");
            if (!validator.isBlank()) {
                http.post().uri(validator).body(Map.of("bucket", bucket, "manifestKey", manifestKey)).retrieve().toBodilessEntity();
            }
        }
        if (!hasValidReceipt(receiptKey, digest, batch, archiveKey)) return new Transfer(0, "Waiting for validation: " + batch.id());
        store.complete(batch, digest);
        return new Transfer(batch.rows(), "Archived and validated " + batch.rows() + " rows · " + batch.id());
    }

    private boolean hasValidReceipt(String key, String digest, ArchiveStore.Batch batch, String archiveKey) throws Exception {
        try {
            JsonNode status = json.readTree(s3.getObjectAsBytes(r -> r.bucket(bucket).key(key)).asByteArray());
            return "VALID".equals(status.path("status").asText()) && digest.equals(status.path("sha256").asText())
                    && batch.id().equals(status.path("batchId").asText()) && archiveKey.equals(status.path("key").asText())
                    && batch.rows() == status.path("rows").asInt(-1);
        } catch (S3Exception failure) {
            if (failure.statusCode() != 404) throw failure;
            return false;
        }
    }

    private void ensureBucket() {
        try { s3.headBucket(r -> r.bucket(bucket)); }
        catch (S3Exception failure) {
            if (failure.statusCode() != 404) throw failure;
            s3.createBucket(r -> r.bucket(bucket));
        }
    }

    private void put(String key, byte[] bytes, String contentType) {
        s3.putObject(r -> r.bucket(bucket).key(key).contentType(contentType), RequestBody.fromBytes(bytes));
    }

    record Transfer(int rows, String summary) {}

    static String sha256(byte[] bytes) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }
}
