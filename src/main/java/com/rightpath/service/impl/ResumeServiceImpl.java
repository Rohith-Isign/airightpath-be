package com.rightpath.service.impl;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Optional;

import org.apache.tika.Tika;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import com.rightpath.dto.ResumeDownload;
import com.rightpath.entity.CandidateProfileResume;
import com.rightpath.entity.JobApplicationForCandidate;
import com.rightpath.exceptions.ResourceNotFoundException;
import com.rightpath.repository.CandidateProfileResumeRepository;
import com.rightpath.repository.JobApplicationForCandidateRepository;
import com.rightpath.service.ResumeService;

import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
public class ResumeServiceImpl implements ResumeService {

	@Autowired
	private JobApplicationForCandidateRepository applicationForCandidateRepository;

	@Autowired
	private CandidateProfileResumeRepository profileResumeRepository;

	private final Tika tika = new Tika();

	@Override
	public void saveResume(MultipartFile file, String email, String jobPrefix) throws IOException {
	    // "Upload Resume" adds/replaces the resume on the candidate's application for
	    // THIS job — the same source view-resume serves and ATS scores
	    // (JobApplicationForCandidate.resumeData) — rather than the orphaned Resume
	    // table. Does not re-run ATS screening; the next screening pass picks it up.
	    JobApplicationForCandidate application = applicationForCandidateRepository
	            .findByJobPrefixAndEmail(jobPrefix, email).stream()
	            .findFirst()
	            .orElseThrow(() -> new ResourceNotFoundException(
	                    "No application found for job prefix '" + jobPrefix + "' and candidate: " + email));

	    application.setResumeFileName(file.getOriginalFilename());
	    application.setContentType(file.getContentType());
	    application.setResumeData(file.getBytes());
	    applicationForCandidateRepository.save(application);
	    log.info("Resume saved for {} (job {})", email, jobPrefix);
	}


	/**
	 * Updates an existing resume file for a user identified by their email.
	 *
	 * @param file  The updated resume file.
	 * @param email The email of the user whose resume needs to be updated.
	 * @return The updated Resume entity.
	 * @throws IOException If there is an issue reading the file data.
	 */
	@Override
	public void updateResume(MultipartFile file, String email) throws IOException {
		// Update the resume the candidate applied with — the same source view-resume
		// serves and ATS scores (JobApplicationForCandidate.resumeData) — rather than
		// the orphaned standalone Resume table. Targets the most recent resume-bearing
		// application (the one view-resume returns). Does not re-run ATS screening; the
		// next screening pass will pick up the new resume.
		// Kept on the profile first, so a candidate who has not applied anywhere can still save one. A resume used to
		// exist only on an application, and the save failed with "no resume found" for anyone without one.
		byte[] data = file.getBytes();
		CandidateProfileResume profile = profileResumeRepository.findByEmailIgnoreCase(email)
				.orElseGet(() -> CandidateProfileResume.builder().email(email).build());
		profile.setFileName(file.getOriginalFilename());
		profile.setContentType(file.getContentType());
		profile.setData(data);
		profile.setUpdatedAt(java.time.LocalDateTime.now());
		profileResumeRepository.save(profile);

		// And on the application the resume view serves, when there is one, so the two never disagree.
		applicationForCandidateRepository.findResumeBearingApplicationsByEmail(email).stream().findFirst()
				.ifPresent(application -> {
					application.setResumeFileName(file.getOriginalFilename());
					application.setContentType(file.getContentType());
					application.setResumeData(data);
					applicationForCandidateRepository.save(application);
				});
		log.info("Resume updated for {}", email);
	}

	/**
	 * Retrieves the resume the candidate submitted with their job application, as a
	 * downloadable payload.
	 *
	 * <p>Reads {@code JobApplicationForCandidate.resumeData} — the same column the ATS
	 * engine scores — so any candidate with an ATS score can view their resume. When a
	 * candidate has applied to multiple jobs the choice is deterministic: the most
	 * recently submitted resume-bearing application (highest id) wins.
	 *
	 * @param email The candidate's email.
	 * @return The resume payload (bytes + filename + content type).
	 * @throws ResourceNotFoundException If no application carries a resume (HTTP 404).
	 */
	@Override
	public ResumeDownload getResumeForDownload(String email, String jobPrefix) {
		if (jobPrefix != null && !jobPrefix.isBlank()) {
			// The file sent with that particular application, not whichever application is the newest.
			JobApplicationForCandidate application = applicationForCandidateRepository
					.findByJobPost_JobPrefixAndUser_Email(jobPrefix, email).orElse(null);
			if (application != null && application.getResumeData() != null && application.getResumeData().length > 0) {
				String fileName = application.getResumeFileName() != null && !application.getResumeFileName().isBlank()
						? application.getResumeFileName()
						: "resume";
				String contentType = application.getContentType() != null && !application.getContentType().isBlank()
						? application.getContentType()
						: MediaType.APPLICATION_OCTET_STREAM_VALUE;
				return new ResumeDownload(application.getResumeData(), fileName, contentType);
			}
		}
		return getResumeForDownload(email);
	}

	@Override
	public Optional<ResumeDownload> getResumeForJobApplication(String email, String jobPrefix) {
		if (email == null || email.isBlank() || jobPrefix == null || jobPrefix.isBlank()) {
			return Optional.empty();
		}
		return applicationForCandidateRepository.findByJobPost_JobPrefixAndUser_Email(jobPrefix, email)
				.filter(application -> application.getResumeData() != null && application.getResumeData().length > 0)
				.map(application -> new ResumeDownload(
						application.getResumeData(),
						application.getResumeFileName() != null && !application.getResumeFileName().isBlank()
								? application.getResumeFileName()
								: "resume",
						application.getContentType() != null && !application.getContentType().isBlank()
								? application.getContentType()
								: MediaType.APPLICATION_OCTET_STREAM_VALUE));
	}

	@Override
	public ResumeDownload getResumeForDownload(String email) {
		JobApplicationForCandidate application = applicationForCandidateRepository
				.findResumeBearingApplicationsByEmail(email).stream()
				.findFirst()
				.orElse(null);
		if (application == null) {
			// No application carries a resume: use the one saved on the profile.
			CandidateProfileResume profile = profileResumeRepository.findByEmailIgnoreCase(email)
					.filter(p -> p.getData() != null && p.getData().length > 0)
					.orElseThrow(() -> new ResourceNotFoundException("Resume not found for candidate: " + email));
			return new ResumeDownload(profile.getData(),
					profile.getFileName() != null && !profile.getFileName().isBlank() ? profile.getFileName() : "resume",
					profile.getContentType() != null && !profile.getContentType().isBlank()
							? profile.getContentType() : MediaType.APPLICATION_OCTET_STREAM_VALUE);
		}

		String fileName = (application.getResumeFileName() != null && !application.getResumeFileName().isBlank())
				? application.getResumeFileName()
				: "resume";
		String contentType = (application.getContentType() != null && !application.getContentType().isBlank())
				? application.getContentType()
				: MediaType.APPLICATION_OCTET_STREAM_VALUE;

		return new ResumeDownload(application.getResumeData(), fileName, contentType);
	}

	public String extractText(byte[] resumeData) {
        try (ByteArrayInputStream inputStream = new ByteArrayInputStream(resumeData)) {
            return tika.parseToString(inputStream);
        } catch (Exception e) {
            log.error("Error parsing resume data", e);
            throw new RuntimeException("Error parsing resume data", e);
        }
    }

}