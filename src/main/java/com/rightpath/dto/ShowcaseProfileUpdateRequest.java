package com.rightpath.dto;

import java.util.List;

import com.rightpath.dto.ShowcaseProfileDto.CustomSectionDto;
import com.rightpath.dto.ShowcaseProfileDto.ProjectSocialLinkDto;

import lombok.Data;

@Data
public class ShowcaseProfileUpdateRequest {

	private String firstName;
	private String lastName;
	private String mobileNumber;
	private String dateOfBirth;
	private String highestEducation;
	private String city;
	private String headline;
	private List<String> technicalSkills;
	private List<String> strengths;
	private List<ProjectSocialLinkDto> projectsAndSocial;
	private List<CustomSectionDto> customSections;
	/**
	 * Optional visibility flag — only applied on Admin/SuperAdmin endpoints; ignored on candidate self-update.
	 */
	private Boolean isPublic;
}
