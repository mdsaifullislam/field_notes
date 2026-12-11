package com.fieldnotes.controller;

import com.fieldnotes.model.User;
import com.fieldnotes.repository.FieldNoteRepository;
import com.fieldnotes.service.AuthService;
import com.fieldnotes.service.FileStorageService;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * Authenticated, ownership-checked download for uploaded note photos.
 * Replaces the old public static /uploads/** resource handler: a photo is
 * only served to the user who uploaded it (new files carry the owner's id
 * in the file name) or, for files uploaded before that scheme, to the owner
 * of a field note referencing the file.
 */
@RestController
@RequestMapping("/api/files")
public class FileController {

    private final FileStorageService fileStorageService;
    private final AuthService authService;
    private final FieldNoteRepository fieldNoteRepository;

    public FileController(FileStorageService fileStorageService,
                          AuthService authService,
                          FieldNoteRepository fieldNoteRepository) {
        this.fileStorageService = fileStorageService;
        this.authService = authService;
        this.fieldNoteRepository = fieldNoteRepository;
    }

    @GetMapping("/{fileName:.+}")
    public ResponseEntity<Resource> downloadFile(@PathVariable String fileName,
                                                 @AuthenticationPrincipal UserDetails userDetails) {
        User user = authService.getCurrentUser(userDetails.getUsername());

        boolean ownedByNamePrefix = fileName.startsWith(user.getId() + "_");
        boolean ownedByNote = !ownedByNamePrefix
                && fieldNoteRepository.existsByPhotoUrlAndUserId("/uploads/" + fileName, user.getId());
        if (!ownedByNamePrefix && !ownedByNote) {
            // 404 rather than 403 so file existence is not leaked.
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "File not found.");
        }

        MediaType mediaType = fileStorageService.mediaTypeFor(fileName);
        if (mediaType == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "File not found.");
        }

        Resource resource = fileStorageService.loadFile(fileName);
        return ResponseEntity.ok()
                .contentType(mediaType)
                .header(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"" + fileName + "\"")
                .header("X-Content-Type-Options", "nosniff")
                .header(HttpHeaders.CACHE_CONTROL, "private, max-age=3600")
                .body(resource);
    }
}
