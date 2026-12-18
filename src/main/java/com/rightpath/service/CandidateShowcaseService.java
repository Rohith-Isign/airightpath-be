package com.rightpath.service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rightpath.dto.ShowcaseProfileDto;
import com.rightpath.dto.ShowcaseProfileDto.CustomSectionDto;
import com.rightpath.dto.ShowcaseProfileDto.ProjectSocialLinkDto;
import com.rightpath.dto.ShowcaseProfileUpdateRequest;
import com.rightpath.entity.CandidateShowcaseProfile;
import com.rightpath.entity.Users;
import com.rightpath.repository.CandidateShowcaseProfileRepository;
import com.rightpath.repository.UsersRepository;

/**
 * Service managing Candidate Public Showcase Profiles, custom sections, and intro videos.
 */
@Service
public class CandidateShowcaseService {

	private static final Path VIDEO_STORAGE_ROOT = Paths.get("uploads", "showcase-videos").toAbsolutePath().normalize();
	private static final Set<String> ALLOWED_VIDEO_TYPES = Set.of(
			"video/mp4",
			"video/webm",
			"video/quicktime",
			"video/x-matroska");

	private final CandidateShowcaseProfileRepository showcaseRepository;
	private final UsersRepository usersRepository;
	private final ObjectMapper objectMapper;
	private final StorageService storageService;
	private final String showcasePrefix;

	public CandidateShowcaseService(
			CandidateShowcaseProfileRepository showcaseRepository,
			UsersRepository usersRepository,
			ObjectMapper objectMapper,
			StorageService storageService,
			@Value("${aws.s3.prefix.showcase:showcase}") String showcasePrefix) {
		this.showcaseRepository = showcaseRepository;
		this.usersRepository = usersRepository;
		this.objectMapper = objectMapper;
		this.storageService = storageService;
		this.showcasePrefix = showcasePrefix;
	}

	@Transactional
	public ShowcaseProfileDto getOrCreateForUser(String email) {
		Users user = requireUser(email);
		CandidateShowcaseProfile profile = showcaseRepository.findByCandidateEmailIgnoreCase(user.getEmail())
				.orElseGet(() -> showcaseRepository.save(createDefaultProfile(user)));
		return toDto(profile, user);
	}

	@Transactional
	public ShowcaseProfileDto updateProfile(
			String targetEmail,
			ShowcaseProfileUpdateRequest request,
			boolean allowPublishToggle,
			String actorEmail) {
		Users user = requireUser(targetEmail);
		CandidateShowcaseProfile profile = showcaseRepository.findByCandidateEmailIgnoreCase(user.getEmail())
				.orElseGet(() -> createDefaultProfile(user));

		if (request.getFirstName() != null && !request.getFirstName().isBlank()) {
			user.setFirstName(request.getFirstName().trim());
		}
		if (request.getLastName() != null && !request.getLastName().isBlank()) {
			user.setLastName(request.getLastName().trim());
		}
		if (request.getMobileNumber() != null && !request.getMobileNumber().isBlank()) {
			user.setMobileNumber(request.getMobileNumber().trim());
		}
		usersRepository.save(user);

		profile.setDateOfBirth(trimOrNull(request.getDateOfBirth()));
		profile.setHighestEducation(trimOrNull(request.getHighestEducation()));
		profile.setCity(trimOrNull(request.getCity()));
		profile.setHeadline(trimOrNull(request.getHeadline()));
		profile.setTechnicalSkillsJson(writeJson(request.getTechnicalSkills()));
		profile.setStrengthsJson(writeJson(request.getStrengths()));
		profile.setProjectsSocialJson(writeJson(request.getProjectsAndSocial()));
		profile.setCustomSectionsJson(writeJson(request.getCustomSections()));

		if (allowPublishToggle && request.getIsPublic() != null) {
			applyPublishState(profile, request.getIsPublic(), actorEmail);
		}

		CandidateShowcaseProfile saved = showcaseRepository.save(profile);
		return toDto(saved, user);
	}

	@Transactional
	public ShowcaseProfileDto setPublicVisibility(String targetEmail, boolean makePublic, String adminEmail) {
		Users user = requireUser(targetEmail);
		CandidateShowcaseProfile profile = showcaseRepository.findByCandidateEmailIgnoreCase(user.getEmail())
				.orElseGet(() -> createDefaultProfile(user));
		applyPublishState(profile, makePublic, adminEmail);
		return toDto(showcaseRepository.save(profile), user);
	}

	@Transactional
	public ShowcaseProfileDto uploadIntroVideo(String targetEmail, MultipartFile file) {
		if (file == null || file.isEmpty()) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Please choose a video file to upload.");
		}
		String contentType = file.getContentType() != null ? file.getContentType().toLowerCase(Locale.ROOT) : "";
		if (!ALLOWED_VIDEO_TYPES.contains(contentType)) {
			throw new ResponseStatusException(
					HttpStatus.BAD_REQUEST,
					"Unsupported video format. Please upload MP4, WebM, MOV, or MKV.");
		}

		Users user = requireUser(targetEmail);
		CandidateShowcaseProfile profile = showcaseRepository.findByCandidateEmailIgnoreCase(user.getEmail())
				.orElseGet(() -> createDefaultProfile(user));

		String ext = extensionForContentType(contentType);
		String safeSlug = profile.getPublicSlug().replaceAll("[^a-zA-Z0-9_-]", "");
		String fileName = safeSlug + "-" + UUID.randomUUID().toString().substring(0, 8) + ext;
		String previousVideoPath = profile.getVideoFilePath();
		String storedReference = storageService.uploadFile(showcasePrefix, fileName, file);

		deleteExistingVideoIfPresent(previousVideoPath);

		profile.setVideoFilePath(storedReference);
		profile.setVideoContentType(contentType);
		return toDto(showcaseRepository.save(profile), user);
	}

	@Transactional
	public ShowcaseProfileDto deleteIntroVideo(String targetEmail) {
		Users user = requireUser(targetEmail);
		CandidateShowcaseProfile profile = showcaseRepository.findByCandidateEmailIgnoreCase(user.getEmail())
				.orElseGet(() -> createDefaultProfile(user));
		String previousVideoPath = profile.getVideoFilePath();
		profile.setVideoFilePath(null);
		profile.setVideoContentType(null);
		CandidateShowcaseProfile saved = showcaseRepository.save(profile);
		deleteExistingVideoIfPresent(previousVideoPath);
		return toDto(saved, user);
	}

	@Transactional(readOnly = true)
	public List<ShowcaseProfileDto> listPublicProfiles() {
		return showcaseRepository.findAllByIsPublicTrueOrderByPublishedAtDesc()
				.stream()
				.map(profile -> usersRepository.findByEmail(profile.getCandidateEmail())
						.map(user -> toDto(profile, user))
						.orElse(null))
				.filter(dto -> dto != null)
				.toList();
	}

	@Transactional(readOnly = true)
	public ShowcaseProfileDto getPublicProfileBySlug(String slug) {
		CandidateShowcaseProfile profile = requirePublicProfile(slug);
		Users user = requireUser(profile.getCandidateEmail());
		return toDto(profile, user);
	}

	@Transactional(readOnly = true)
	public VideoStreamPayload getPublicVideoResource(String slug) {
		CandidateShowcaseProfile profile = requirePublicProfile(slug);
		return buildVideoPayload(profile);
	}

	@Transactional(readOnly = true)
	public VideoStreamPayload getProtectedVideoResource(String email) {
		CandidateShowcaseProfile profile = showcaseRepository.findByCandidateEmailIgnoreCase(email)
				.orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Showcase profile not found."));
		return buildVideoPayload(profile);
	}

	@Transactional(readOnly = true)
	public byte[] getPublicPhotoBySlug(String slug) {
		CandidateShowcaseProfile profile = requirePublicProfile(slug);
		Users user = requireUser(profile.getCandidateEmail());
		return user.getProfileImage();
	}

	private VideoStreamPayload buildVideoPayload(CandidateShowcaseProfile profile) {
		String storedPath = profile.getVideoFilePath();
		if (storedPath == null || storedPath.isBlank()) {
			throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Intro video not uploaded.");
		}
		String contentType = profile.getVideoContentType() != null ? profile.getVideoContentType() : "video/mp4";
        if (!ALLOWED_VIDEO_TYPES.contains(contentType)) contentType = "video/mp4";
        if (storedPath.startsWith("s3://")) {
            long size;
            try {
                size = storageService.objectSize(storedPath).orElse(0L);
            } catch (RuntimeException ex) {
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Video storage unavailable.");
            }
            if (size <= 0) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Intro video file not found.");
            return new VideoStreamPayload(size, contentType,
                    (start, end) -> storageService.openRange(storedPath, start, end));
        }
        Path path = Paths.get(storedPath).toAbsolutePath().normalize();
        try {
            if (!path.startsWith(VIDEO_STORAGE_ROOT) || !Files.isRegularFile(path)
                    || !path.toRealPath().startsWith(VIDEO_STORAGE_ROOT.toRealPath())) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Intro video file not found.");
            }
            long size = Files.size(path);
            if (size <= 0) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Intro video file not found.");
            return new VideoStreamPayload(size, contentType, (start, end) -> {
                var channel = Files.newByteChannel(path);
                try {
                    channel.position(start);
                    return java.nio.channels.Channels.newInputStream(channel);
                } catch (IOException ex) {
                    channel.close();
                    throw ex;
                }
            });
        } catch (IOException ex) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Intro video file not found.");
        }
	}

	private CandidateShowcaseProfile requirePublicProfile(String slug) {
		CandidateShowcaseProfile profile = showcaseRepository.findByPublicSlugIgnoreCase(slug)
				.orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Public profile not found."));
		if (!profile.isPublic()) {
			throw new ResponseStatusException(HttpStatus.NOT_FOUND, "This profile is not public.");
		}
		return profile;
	}

	private Users requireUser(String email) {
		return usersRepository.findByEmail(email)
				.orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found: " + email));
	}

	private CandidateShowcaseProfile createDefaultProfile(Users user) {
		CandidateShowcaseProfile profile = new CandidateShowcaseProfile();
		profile.setCandidateEmail(user.getEmail());
		profile.setPublicSlug(generateUniqueSlug(user));
		profile.setPublic(false);
		return profile;
	}

	private void applyPublishState(CandidateShowcaseProfile profile, boolean makePublic, String actorEmail) {
		profile.setPublic(makePublic);
		if (makePublic) {
			profile.setPublishedBy(actorEmail);
			profile.setPublishedAt(LocalDateTime.now());
		} else {
			profile.setPublishedBy(null);
			profile.setPublishedAt(null);
		}
	}

	private String generateUniqueSlug(Users user) {
		String raw = ((user.getFirstName() != null ? user.getFirstName() : "") + "-"
				+ (user.getLastName() != null ? user.getLastName() : ""))
				.toLowerCase(Locale.ROOT)
				.replaceAll("[^a-z0-9]+", "-")
				.replaceAll("^-+|-+$", "");
		if (raw.isBlank()) {
			raw = "candidate";
		}
		String candidateSlug = raw + "-" + UUID.randomUUID().toString().substring(0, 6);
		while (showcaseRepository.existsByPublicSlugIgnoreCase(candidateSlug)) {
			candidateSlug = raw + "-" + UUID.randomUUID().toString().substring(0, 6);
		}
		return candidateSlug;
	}

	private void deleteExistingVideoIfPresent(String existingPath) {
		if (existingPath == null || existingPath.isBlank()) {
			return;
		}
		try {
			if (existingPath.startsWith("s3://")) {
				storageService.deleteObject(existingPath);
				return;
			}
			Path p = Paths.get(existingPath).toAbsolutePath().normalize();
			if (p.startsWith(VIDEO_STORAGE_ROOT)) {
				Files.deleteIfExists(p);
			}
		} catch (Exception ignored) {
			// Best-effort cleanup of replaced video file
		}
	}

	private String extensionForContentType(String contentType) {
		return switch (contentType) {
		case "video/webm" -> ".webm";
		case "video/quicktime" -> ".mov";
		case "video/x-matroska" -> ".mkv";
		default -> ".mp4";
		};
	}

	private String trimOrNull(String value) {
		if (value == null) return null;
		String trimmed = value.trim();
		return trimmed.isEmpty() ? null : trimmed;
	}

	private String writeJson(Object value) {
		if (value == null) return "[]";
		try {
			return objectMapper.writeValueAsString(value);
		} catch (Exception ex) {
			return "[]";
		}
	}

	private <T> List<T> readJsonList(String json, TypeReference<List<T>> typeRef) {
		if (json == null || json.isBlank()) return Collections.emptyList();
		try {
			List<T> parsed = objectMapper.readValue(json, typeRef);
			return parsed != null ? parsed : Collections.emptyList();
		} catch (Exception ex) {
			return Collections.emptyList();
		}
	}

	private ShowcaseProfileDto toDto(CandidateShowcaseProfile profile, Users user) {
		boolean hasVideo = profile.getVideoFilePath() != null && !profile.getVideoFilePath().isBlank();
		boolean hasPhoto = user.getProfileImage() != null && user.getProfileImage().length > 0;
		String slug = profile.getPublicSlug();

		return new ShowcaseProfileDto(
				user.getEmail(),
				user.getFirstName(),
				user.getLastName(),
				user.getMobileNumber(),
				slug,
				profile.getDateOfBirth(),
				profile.getHighestEducation(),
				profile.getCity(),
				profile.getHeadline(),
				readJsonList(profile.getTechnicalSkillsJson(), new TypeReference<List<String>>() {}),
				readJsonList(profile.getStrengthsJson(), new TypeReference<List<String>>() {}),
				readJsonList(profile.getProjectsSocialJson(), new TypeReference<List<ProjectSocialLinkDto>>() {}),
				readJsonList(profile.getCustomSectionsJson(), new TypeReference<List<CustomSectionDto>>() {}),
				hasVideo,
				hasPhoto,
				hasVideo ? "/api/showcase/public/" + slug + "/video" : null,
				hasPhoto ? "/api/showcase/public/" + slug + "/photo" : null,
				profile.isPublic(),
				profile.getPublishedBy(),
				profile.getPublishedAt(),
				profile.getUpdatedAt());
	}

	@FunctionalInterface
    public interface VideoRangeSource {
        java.io.InputStream open(long start, long end) throws IOException;
    }

    public record VideoStreamPayload(long size, String contentType, VideoRangeSource source) {}
}
