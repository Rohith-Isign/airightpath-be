package com.rightpath.controller;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.io.ByteArrayInputStream;
import java.util.Arrays;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rightpath.entity.CandidateShowcaseProfile;
import com.rightpath.repository.CandidateShowcaseProfileRepository;
import com.rightpath.repository.UsersRepository;
import com.rightpath.service.CandidateShowcaseService;
import com.rightpath.service.CandidateShowcaseService.VideoStreamPayload;
import com.rightpath.service.CandidateShowcaseService.VideoRangeSource;
import com.rightpath.service.StorageService;

class CandidateShowcaseVideoTest {
    private final CandidateShowcaseService service = mock(CandidateShowcaseService.class);
    private final VideoRangeSource source = mock(VideoRangeSource.class);
    private MockMvc mvc;
    private boolean closed;
    private static final byte[] VIDEO = "0123456789".getBytes(java.nio.charset.StandardCharsets.UTF_8);

    @BeforeEach
    void setup() throws Exception {
        mvc = MockMvcBuilders.standaloneSetup(new CandidateShowcaseController(service)).build();
        when(service.getPublicVideoResource("published")).thenReturn(new VideoStreamPayload(10, "video/mp4", source));
        when(source.open(anyLong(), anyLong())).thenAnswer(invocation -> {
            int start = ((Long) invocation.getArgument(0)).intValue();
            int end = ((Long) invocation.getArgument(1)).intValue();
            return new ByteArrayInputStream(Arrays.copyOfRange(VIDEO, start, end + 1)) {
                @Override public void close() { closed = true; }
            };
        });
    }

    @Test void servesBytesWithoutStorageRedirect() throws Exception {
        mvc.perform(get("/api/showcase/public/published/video"))
            .andExpect(status().isOk()).andExpect(content().bytes(VIDEO))
            .andExpect(header().doesNotExist("Location"))
            .andExpect(header().string("Cache-Control", "private, no-store"))
            .andExpect(header().string("Content-Length", "10"));
        assertTrue(closed);
    }

    @Test void supportsSeekingAndClosesStream() throws Exception {
        mvc.perform(get("/api/showcase/public/published/video").header("Range", "bytes=3-5"))
            .andExpect(status().isPartialContent()).andExpect(content().string("345"))
            .andExpect(header().string("Content-Range", "bytes 3-5/10"))
            .andExpect(header().string("Content-Length", "3"));
        verify(source).open(3, 5);
        assertTrue(closed);
    }

    @Test void supportsSuffixAndOpenEndedRanges() throws Exception {
        mvc.perform(get("/api/showcase/public/published/video").header("Range", "bytes=-2"))
            .andExpect(status().isPartialContent()).andExpect(content().string("89"));
        mvc.perform(get("/api/showcase/public/published/video").header("Range", "bytes=7-"))
            .andExpect(status().isPartialContent()).andExpect(content().string("789"));
    }

    @Test void rejectsInvalidAndMultipartRangesWithoutOpeningStorage() throws Exception {
        for (String range : new String[]{"bytes=20-", "bytes=5-2", "bytes=-0", "bytes=0-1,3-4", "invalid"}) {
            mvc.perform(get("/api/showcase/public/published/video").header("Range", range))
                .andExpect(status().isRequestedRangeNotSatisfiable())
                .andExpect(header().string("Content-Range", "bytes */10"));
        }
        verifyNoInteractions(source);
    }

    @Test void storageFailureDoesNotExposeBucketOrSignedUrl() throws Exception {
        when(source.open(anyLong(), anyLong())).thenThrow(new IllegalStateException("s3://private-bucket/secret"));
        var response = mvc.perform(get("/api/showcase/public/published/video"))
            .andExpect(status().isBadGateway()).andExpect(header().doesNotExist("Location"))
            .andReturn().getResponse();
        assertFalse(response.getErrorMessage().contains("private-bucket"));
    }

    @Test void unpublishedProfileNeverTouchesStorage() {
        var repository = mock(CandidateShowcaseProfileRepository.class);
        var storage = mock(StorageService.class);
        var profile = new CandidateShowcaseProfile();
        profile.setPublic(false);
        profile.setVideoFilePath("s3://private-bucket/showcase/intro.mp4");
        when(repository.findByPublicSlugIgnoreCase("private")).thenReturn(Optional.of(profile));
        var actual = new CandidateShowcaseService(repository, mock(UsersRepository.class), new ObjectMapper(), storage, "showcase");
        var exception = assertThrows(ResponseStatusException.class, () -> actual.getPublicVideoResource("private"));
        assertEquals(HttpStatus.NOT_FOUND, exception.getStatusCode());
        verifyNoInteractions(storage);
    }

    @Test void publishedS3VideoUsesRangeStreamInsteadOfPresigning() throws Exception {
        var repository = mock(CandidateShowcaseProfileRepository.class);
        var storage = mock(StorageService.class);
        var profile = new CandidateShowcaseProfile();
        profile.setPublic(true);
        profile.setVideoFilePath("s3://private-bucket/showcase/intro.mp4");
        when(repository.findByPublicSlugIgnoreCase("published")).thenReturn(Optional.of(profile));
        when(storage.objectSize(profile.getVideoFilePath())).thenReturn(Optional.of(10L));
        when(storage.openRange(profile.getVideoFilePath(), 2, 4)).thenReturn(new ByteArrayInputStream(new byte[3]));
        var actual = new CandidateShowcaseService(repository, mock(UsersRepository.class), new ObjectMapper(), storage, "showcase");
        var payload = actual.getPublicVideoResource("published");
        assertEquals(10, payload.size());
        try (var stream = payload.source().open(2, 4)) { assertEquals(3, stream.readAllBytes().length); }
        verify(storage, never()).presignedUrl(anyString(), any());
    }
}
