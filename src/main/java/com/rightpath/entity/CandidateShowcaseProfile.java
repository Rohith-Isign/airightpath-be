package com.rightpath.entity;

import java.time.LocalDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Lob;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Candidate Public Showcase Profile entity.
 *
 * Business Logic:
 * - Stores extended portfolio fields (education, city, DOB, skills, strengths,
 *   projects/social links, custom sections, and intro video path) separately from
 *   authentication credentials on {@link Users}.
 * - Visibility (`isPublic`) defaults to false and can ONLY be toggled by ADMIN or
 *   SUPER_ADMIN from User Management.
 */
@Entity
@Data
@NoArgsConstructor
@AllArgsConstructor
@Table(name = "candidate_showcase_profiles")
public class CandidateShowcaseProfile {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(nullable = false, unique = true, length = 254)
	private String candidateEmail;

	@Column(nullable = false, unique = true, length = 120)
	private String publicSlug;

	@Column(length = 40)
	private String dateOfBirth;

	@Column(length = 160)
	private String highestEducation;

	@Column(length = 120)
	private String city;

	@Column(length = 500)
	private String headline;

	@Lob
	@Column(columnDefinition = "LONGTEXT")
	private String technicalSkillsJson;

	@Lob
	@Column(columnDefinition = "LONGTEXT")
	private String strengthsJson;

	@Lob
	@Column(columnDefinition = "LONGTEXT")
	private String projectsSocialJson;

	@Lob
	@Column(columnDefinition = "LONGTEXT")
	private String customSectionsJson;

	@Column(length = 500)
	private String videoFilePath;

	@Column(length = 120)
	private String videoContentType;

	@Column(nullable = false)
	private boolean isPublic = false;

	@Column(length = 254)
	private String publishedBy;

	private LocalDateTime publishedAt;

	private LocalDateTime createdAt;

	private LocalDateTime updatedAt;

	@PrePersist
	protected void onCreate() {
		this.createdAt = LocalDateTime.now();
		this.updatedAt = LocalDateTime.now();
	}

	@PreUpdate
	protected void onUpdate() {
		this.updatedAt = LocalDateTime.now();
	}
}
