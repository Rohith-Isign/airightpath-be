package com.rightpath.service.learning;

import java.util.Arrays;
import java.util.List;
import java.util.Set;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.rightpath.dto.learning.LearningDtos.AccessPreview;
import com.rightpath.dto.learning.LearningDtos.AccessPreviewRequest;
import com.rightpath.dto.learning.LearningDtos.CandidateAccessUpdate;
import com.rightpath.dto.learning.LearningDtos.CandidateAccessView;
import com.rightpath.dto.learning.LearningDtos.JobResultVisibility;
import com.rightpath.dto.learning.LearningDtos.SkillGap;
import com.rightpath.dto.learning.LearningDtos.SkillGapReport;
import com.rightpath.dto.learning.LearningDtos.SkillStrength;
import com.rightpath.enums.ResultLevel;

/**
 * The Manage Access drawer in Admin → User Management: read a candidate's
 * result visibility and plans, save them, and preview what the candidate will
 * see before saving. Staff only; the controller checks LEARNING_MANAGE.
 */
@Service
public class CandidateAccessAdminService {

    private final LearningEntitlementService entitlements;
    private final SkillGapAnalyzer analyzer;

    public CandidateAccessAdminService(LearningEntitlementService entitlements, SkillGapAnalyzer analyzer) {
        this.entitlements = entitlements;
        this.analyzer = analyzer;
    }

    @Transactional(readOnly = true)
    public CandidateAccessView view(String email) {
        return new CandidateAccessView(entitlements.view(email), entitlements.overrides(email, analyzer::jobTitle),
                analyzer.allJobs(email));
    }

    @Transactional
    public CandidateAccessView update(String email, CandidateAccessUpdate request, String staffEmail) {
        entitlements.update(email, request, staffEmail);
        return view(email);
    }

    /**
     * What the candidate would see for one job under the drawer's settings,
     * saved or not: which levels show, their scores, and the skill analysis
     * built from only those. Nothing is written.
     */
    @Transactional(readOnly = true)
    public AccessPreview preview(String email, AccessPreviewRequest request) {
        JobResultVisibility override = request.jobOverrides() == null ? null
                : request.jobOverrides().stream().filter(o -> request.jobPrefix().equals(o.jobPrefix())).findFirst()
                        .orElse(null);
        Set<ResultLevel> visible = LearningEntitlementService.resolve(request.results(), override);
        SkillGapReport report = analyzer.analyze(email, request.jobPrefix(), visible);
        return toPreview(report, visible);
    }

    static AccessPreview toPreview(SkillGapReport report, Set<ResultLevel> visible) {
        List<String> shown = Arrays.stream(ResultLevel.values()).filter(visible::contains).map(Enum::name).toList();
        List<String> hidden = Arrays.stream(ResultLevel.values()).filter(l -> !visible.contains(l)).map(Enum::name)
                .toList();
        return new AccessPreview(report.jobPrefix(), report.jobTitle(), shown, hidden, report.sources(),
                report.strengths().stream().map(SkillStrength::skillName).toList(),
                report.gaps().stream().filter(g -> !"NOT_ASSESSED".equals(g.status())).map(SkillGap::skillName)
                        .toList(),
                report.gaps().stream().filter(g -> "NOT_ASSESSED".equals(g.status())).map(SkillGap::skillName)
                        .toList());
    }
}
