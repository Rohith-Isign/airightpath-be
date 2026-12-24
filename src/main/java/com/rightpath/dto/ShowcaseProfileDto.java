package com.rightpath.dto;

import java.time.LocalDateTime;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonProperty;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class ShowcaseProfileDto {

	private String candidateEmail;
	private String firstName;
	private String lastName;
	private String mobileNumber;
	private String publicSlug;
	private String dateOfBirth;
	private String highestEducation;
	private String city;
	private String headline;
	private List<String> technicalSkills;
	private List<String> strengths;
	private List<ProjectSocialLinkDto> projectsAndSocial;
	private List<CustomSectionDto> customSections;
	private boolean hasVideo;
	private boolean hasPhoto;
	private String videoUrl;
	private String photoUrl;
	@JsonProperty("isPublic")
	private boolean isPublic;
	private String publishedBy;
	private LocalDateTime publishedAt;
	private LocalDateTime updatedAt;

	@Data
	@NoArgsConstructor
	@AllArgsConstructor
	public static class ProjectSocialLinkDto {
		private String label;
		private String url;
		private String description;
	}

	@Data
	@NoArgsConstructor
	@AllArgsConstructor
	public static class CustomSectionDto {
		private String title;
		private List<String> items;
	}
}
