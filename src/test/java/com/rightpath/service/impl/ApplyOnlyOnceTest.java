package com.rightpath.service.impl;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import com.rightpath.dto.JobApplicationForCandidateDTO;
import com.rightpath.entity.JobApplicationForCandidate;
import com.rightpath.entity.JobPost;
import com.rightpath.entity.Users;
import com.rightpath.repository.JobApplicationForCandidateRepository;
import com.rightpath.repository.JobPostRepository;
import com.rightpath.repository.UsersRepository;
import com.rightpath.util.BusinessSchedule;

/** A candidate who submits the same application twice must end up with one row, not two. */
class ApplyOnlyOnceTest {

	private static final String PREFIX = "DEV-2026-001";
	private static final String EMAIL = "candidate@example.test";

	@Test
	void aSecondApplicationForTheSameJobIsRefused() {
		JobApplicationForCandidateRepository applications = mock(JobApplicationForCandidateRepository.class);
		UsersRepository users = mock(UsersRepository.class);
		JobPostRepository jobPosts = mock(JobPostRepository.class);
		JobApplicationForCandidateServiceImpl service =
				new JobApplicationForCandidateServiceImpl(applications, users, jobPosts, "https://example.test");
		BusinessSchedule schedule = mock(BusinessSchedule.class);
		when(schedule.today()).thenReturn(LocalDate.now());
		ReflectionTestUtils.setField(service, "businessSchedule", schedule);

		when(users.findByEmailForApplicationUpdate(EMAIL)).thenReturn(Optional.of(new Users()));
		when(jobPosts.findByJobPrefix(PREFIX)).thenReturn(Optional.of(JobPost.builder()
				.jobPrefix(PREFIX)
				.jobTitle("Developer")
				.applicationDeadline(LocalDate.now().plusDays(30))
				.build()));
		when(applications.existsByJobPost_JobPrefixAndUser_Email(PREFIX, EMAIL)).thenReturn(true);

		JobApplicationForCandidateDTO dto = new JobApplicationForCandidateDTO();
		dto.setEmail(EMAIL);
		dto.setJobPrefix(PREFIX);

		assertThrows(IllegalStateException.class, () -> service.applyForJob(dto));
		verify(applications, never()).save(any(JobApplicationForCandidate.class));
	}
}
