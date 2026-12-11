package com.fieldnotes.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.core.io.UrlResource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.io.InputStream;
import java.net.MalformedURLException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.Map;
import java.util.UUID;

@Service
public class FileStorageService {

    /**
     * Image types accepted for note photos, keyed by the extension we store
     * them under. The type is decided by sniffing the file's magic bytes,
     * never by trusting the client-supplied filename or Content-Type.
     */
    private static final Map<String, MediaType> ALLOWED_IMAGE_TYPES = Map.of(
            ".jpg", MediaType.IMAGE_JPEG,
            ".png", MediaType.IMAGE_PNG,
            ".gif", MediaType.IMAGE_GIF,
            ".webp", MediaType.parseMediaType("image/webp"));

    private final Path fileStorageLocation;

    public FileStorageService(@Value("${app.upload.dir:uploads}") String uploadDir) {
        this.fileStorageLocation = Paths.get(uploadDir).toAbsolutePath().normalize();
        try {
            Files.createDirectories(this.fileStorageLocation);
        } catch (Exception ex) {
            throw new RuntimeException("Could not create the directory where the uploaded files will be stored.", ex);
        }
    }

    /**
     * Stores an uploaded photo under a name prefixed with the owner's user id
     * ({@code <userId>_<uuid>.<ext>}) so downloads can be ownership-checked
     * without a database lookup. Returns the API path the client stores as
     * the note's photoUrl; it is NOT a public static URL.
     */
    public String storeFile(MultipartFile file, Long ownerUserId) {
        if (file == null || file.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Uploaded file is empty.");
        }

        byte[] header = new byte[12];
        int headerLength;
        try (InputStream inputStream = file.getInputStream()) {
            headerLength = inputStream.readNBytes(header, 0, header.length);
        } catch (IOException ex) {
            throw new RuntimeException("Could not read uploaded file. Please try again!", ex);
        }

        String extension = sniffImageExtension(header, headerLength);
        if (extension == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Only JPEG, PNG, GIF or WebP images are allowed.");
        }

        String fileName = ownerUserId + "_" + UUID.randomUUID() + extension;
        Path targetLocation = this.fileStorageLocation.resolve(fileName).normalize();
        if (!targetLocation.startsWith(this.fileStorageLocation)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid file name.");
        }

        try (InputStream inputStream = file.getInputStream()) {
            Files.copy(inputStream, targetLocation, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException ex) {
            throw new RuntimeException("Could not store file " + fileName + ". Please try again!", ex);
        }

        return "/api/files/" + fileName;
    }

    /**
     * Loads a stored file for download. The caller is responsible for the
     * ownership check before calling this.
     */
    public Resource loadFile(String fileName) {
        Path filePath = this.fileStorageLocation.resolve(fileName).normalize();
        if (!filePath.startsWith(this.fileStorageLocation)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid file name.");
        }
        try {
            Resource resource = new UrlResource(filePath.toUri());
            if (resource.exists() && resource.isReadable()) {
                return resource;
            }
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "File not found.");
        } catch (MalformedURLException ex) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "File not found.");
        }
    }

    /** Media type for a stored file name, or null if it is not an allowed image. */
    public MediaType mediaTypeFor(String fileName) {
        int extIndex = fileName.lastIndexOf('.');
        if (extIndex < 0) {
            return null;
        }
        return ALLOWED_IMAGE_TYPES.get(fileName.substring(extIndex).toLowerCase());
    }

    /**
     * Returns the stored extension for the image type identified by the
     * file's magic bytes, or null if the content is not an allowed image.
     */
    private String sniffImageExtension(byte[] header, int length) {
        if (length >= 3
                && (header[0] & 0xFF) == 0xFF
                && (header[1] & 0xFF) == 0xD8
                && (header[2] & 0xFF) == 0xFF) {
            return ".jpg";
        }
        if (length >= 8
                && (header[0] & 0xFF) == 0x89
                && header[1] == 'P' && header[2] == 'N' && header[3] == 'G'
                && (header[4] & 0xFF) == 0x0D && (header[5] & 0xFF) == 0x0A
                && (header[6] & 0xFF) == 0x1A && (header[7] & 0xFF) == 0x0A) {
            return ".png";
        }
        if (length >= 6
                && header[0] == 'G' && header[1] == 'I' && header[2] == 'F'
                && header[3] == '8' && (header[4] == '7' || header[4] == '9')
                && header[5] == 'a') {
            return ".gif";
        }
        if (length >= 12
                && header[0] == 'R' && header[1] == 'I' && header[2] == 'F' && header[3] == 'F'
                && header[8] == 'W' && header[9] == 'E' && header[10] == 'B' && header[11] == 'P') {
            return ".webp";
        }
        return null;
    }
}
