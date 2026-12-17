package com.rightpath.controller;

import java.net.URI;
import java.util.List;
import java.util.Map;

import org.springframework.core.io.Resource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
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
	public ResponseEntity<Resource> getMyVideo(Authentication auth) {
		return videoResponse(showcaseService.getProtectedVideoResource(auth.getName()));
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
	public ResponseEntity<Resource> getVideoForAdmin(@PathVariable String email) {
		return videoResponse(showcaseService.getProtectedVideoResource(email));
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
	public ResponseEntity<Resource> getPublicVideo(@PathVariable String slug) {
		return videoResponse(showcaseService.getPublicVideoResource(slug));
	}

	private ResponseEntity<Resource> videoResponse(VideoStreamPayload payload) {
		if (payload.presignedUrl() != null) {
			return ResponseEntity.status(HttpStatus.FOUND)
					.location(URI.create(payload.presignedUrl()))
					.build();
		}
		return ResponseEntity.ok()
				.contentType(MediaType.parseMediaType(payload.contentType()))
				.body(payload.resource());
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
