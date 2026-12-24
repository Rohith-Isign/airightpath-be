package com.rightpath.controller;

import java.io.IOException;
import java.io.InputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.List;
import java.util.Map;

import org.springframework.http.HttpRange;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.rightpath.dto.ShowcaseProfileDto;
import com.rightpath.dto.ShowcaseProfileUpdateRequest;
import com.rightpath.service.CandidateShowcaseService;
import com.rightpath.service.CandidateShowcaseService.VideoStreamPayload;

/**
 * Controller for Candidate Public Showcase Profiles, custom sections, and intro videos.
 */
@RestController
@RequestMapping("/api/showcase")
public class CandidateShowcaseController {

	private final CandidateShowcaseService showcaseService;

	public CandidateShowcaseController(CandidateShowcaseService showcaseService) {
		this.showcaseService = showcaseService;
	}

	@GetMapping("/me")
	public ResponseEntity<ShowcaseProfileDto> getMyShowcase(Authentication auth) {
		return ResponseEntity.ok(showcaseService.getOrCreateForUser(auth.getName()));
	}

	@PutMapping("/me")
	public ResponseEntity<ShowcaseProfileDto> updateMyShowcase(
			Authentication auth,
			@RequestBody ShowcaseProfileUpdateRequest request) {
		return ResponseEntity.ok(showcaseService.updateProfile(auth.getName(), request, false, auth.getName()));
	}

	@PostMapping(value = "/me/video", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
	public ResponseEntity<ShowcaseProfileDto> uploadMyVideo(
			Authentication auth,
			@RequestParam("video") MultipartFile video) {
		return ResponseEntity.ok(showcaseService.uploadIntroVideo(auth.getName(), video));
	}

	@GetMapping("/me/video")
	public void getMyVideo(Authentication auth, HttpServletRequest request, HttpServletResponse response) throws IOException {
		videoResponse(showcaseService.getProtectedVideoResource(auth.getName()), request, response);
	}

	@DeleteMapping("/me/video")
	public ResponseEntity<ShowcaseProfileDto> deleteMyVideo(Authentication auth) {
		return ResponseEntity.ok(showcaseService.deleteIntroVideo(auth.getName()));
	}

	@GetMapping("/admin/users/{email}")
	@PreAuthorize("hasAnyRole('ADMIN', 'SUPER_ADMIN')")
	public ResponseEntity<ShowcaseProfileDto> getShowcaseForAdmin(@PathVariable String email) {
		return ResponseEntity.ok(showcaseService.getOrCreateForUser(email));
	}

	@PutMapping("/admin/users/{email}")
	@PreAuthorize("hasAnyRole('ADMIN', 'SUPER_ADMIN')")
	public ResponseEntity<ShowcaseProfileDto> updateShowcaseByAdmin(
			@PathVariable String email,
			@RequestBody ShowcaseProfileUpdateRequest request,
			Authentication auth) {
		return ResponseEntity.ok(showcaseService.updateProfile(email, request, true, auth.getName()));
	}

	@PostMapping(value = "/admin/users/{email}/video", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
	@PreAuthorize("hasAnyRole('ADMIN', 'SUPER_ADMIN')")
	public ResponseEntity<ShowcaseProfileDto> uploadVideoByAdmin(
			@PathVariable String email,
			@RequestParam("video") MultipartFile video) {
		return ResponseEntity.ok(showcaseService.uploadIntroVideo(email, video));
	}

	@PutMapping("/admin/users/{email}/publish")
	@PreAuthorize("hasAnyRole('ADMIN', 'SUPER_ADMIN')")
	public ResponseEntity<ShowcaseProfileDto> publishShowcase(
			@PathVariable String email,
			@RequestBody Map<String, Boolean> body,
			Authentication auth) {
		boolean makePublic = Boolean.TRUE.equals(body.get("isPublic"));
		return ResponseEntity.ok(showcaseService.setPublicVisibility(email, makePublic, auth.getName()));
	}

	@GetMapping("/admin/users/{email}/video")
	@PreAuthorize("hasAnyRole('ADMIN', 'SUPER_ADMIN')")
	public void getVideoForAdmin(@PathVariable String email, HttpServletRequest request, HttpServletResponse response) throws IOException {
		videoResponse(showcaseService.getProtectedVideoResource(email), request, response);
	}

	@DeleteMapping("/admin/users/{email}/video")
	@PreAuthorize("hasAnyRole('ADMIN', 'SUPER_ADMIN')")
	public ResponseEntity<ShowcaseProfileDto> deleteVideoByAdmin(@PathVariable String email) {
		return ResponseEntity.ok(showcaseService.deleteIntroVideo(email));
	}

	@GetMapping("/public")
	public ResponseEntity<List<ShowcaseProfileDto>> listPublicShowcases() {
		return ResponseEntity.ok(showcaseService.listPublicProfiles());
	}

	@GetMapping("/public/{slug}")
	public ResponseEntity<ShowcaseProfileDto> getPublicShowcase(@PathVariable String slug) {
		return ResponseEntity.ok(showcaseService.getPublicProfileBySlug(slug));
	}

	@GetMapping("/public/{slug}/video")
	public void getPublicVideo(@PathVariable String slug, HttpServletRequest request, HttpServletResponse response) throws IOException {
		videoResponse(showcaseService.getPublicVideoResource(slug), request, response);
	}

    private void videoResponse(VideoStreamPayload payload, HttpServletRequest request,
            HttpServletResponse response) throws IOException {
        response.setHeader("Cache-Control", "private, no-store");
        response.setHeader("X-Content-Type-Options", "nosniff");
        response.setHeader("Accept-Ranges", "bytes");
        long start = 0;
        long end = payload.size() - 1;
        String rangeHeader = request.getHeader("Range");
        boolean partial = rangeHeader != null && request.getHeader("If-Range") == null;
        if (partial) {
            try {
                var ranges = HttpRange.parseRanges(rangeHeader);
                // Video players use single ranges. Reject multipart requests to bound work.
                if (ranges.size() != 1) throw new IllegalArgumentException();
                start = ranges.getFirst().getRangeStart(payload.size());
                end = ranges.getFirst().getRangeEnd(payload.size());
                if (start < 0 || start > end || start >= payload.size()) throw new IllegalArgumentException();
            } catch (IllegalArgumentException ex) {
                response.setStatus(416);
                response.setHeader("Content-Range", "bytes */" + payload.size());
                return;
            }
        }
        // Open before committing headers, so upstream failures remain generic HTTP errors.
        InputStream stream;
        try {
            stream = payload.source().open(start, end);
        } catch (IOException | RuntimeException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Video storage unavailable.");
        }
        try (stream) {
            response.setStatus(partial ? 206 : 200);
            response.setContentType(payload.contentType());
            response.setHeader("Content-Disposition", "inline");
            response.setContentLengthLong(end - start + 1);
            if (partial) response.setHeader("Content-Range", "bytes " + start + "-" + end + "/" + payload.size());
            byte[] buffer = new byte[64 * 1024];
            long remaining = end - start + 1;
            var output = response.getOutputStream();
            while (remaining > 0) {
                int count = stream.read(buffer, 0, (int) Math.min(buffer.length, remaining));
                if (count < 0) throw new IOException("Video stream ended early");
                output.write(buffer, 0, count);
                remaining -= count;
            }
        }
    }

	@GetMapping("/public/{slug}/photo")
	public ResponseEntity<byte[]> getPublicPhoto(@PathVariable String slug) {
		byte[] image = showcaseService.getPublicPhotoBySlug(slug);
		if (image == null || image.length == 0) {
			return ResponseEntity.noContent().build();
		}
		return ResponseEntity.ok().contentType(MediaType.IMAGE_JPEG).body(image);
	}
}
