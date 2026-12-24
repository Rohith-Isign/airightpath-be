package com.rightpath.util;

import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Component;

import com.rightpath.entity.EvaluationCategory;
import com.rightpath.enums.InterviewRound;
import com.rightpath.repository.EvaluationCategoryRepository;

@Component
public class EvaluationCategoryFormatter {

    private final EvaluationCategoryRepository evaluationCategoryRepository;

    // Defaults, per round, used when neither the round nor the job has a list.
    //
    // Split because the two rounds are different interviews.
    //
    // L2 is the technical round, so it is scored on technical ability only: Technical Skills and Programming carry
    // 75% of the weight, and the interviewer divides its questions by these weights, so about three in four
    // questions are technical or coding. Communication, culture fit and delivery are not scored here; they belong
    // to the behavioural round (L3). Programming is scored from the code or logic the candidate wrote in the
    // notepad, which is read and never run.
    //
    // L3 previously inherited the old combined list, which is why a behavioural round came back with a Programming
    // score for questions it never asked. Its categories are the ones a behavioural interview can evidence.
    // Either list can be replaced per job from /api/prompts/evaluation-categories; a job with its own list keeps it.
    private static final List<DefaultCategory> L2_DEFAULTS = List.of(
            new DefaultCategory("Technical Skills", 40,
                    "Depth and correctness of knowledge in the technologies this role needs"),
            new DefaultCategory("Programming", 35,
                    "Correctness, edge cases, complexity and structure of the code or logic written in the notepad"),
            new DefaultCategory("Problem Solving", 15,
                    "Analytical thinking, debugging and how a problem is approached and broken down"),
            new DefaultCategory("Logical Reasoning", 10,
                    "Sound reasoning, and whether conclusions follow from what was said")
    );

    /** L3, the advanced technical round: the same technical areas, pitched at depth, plus fit for the role. */
    private static final List<DefaultCategory> L3_DEFAULTS = List.of(
            new DefaultCategory("Advanced Technical Knowledge", 30,
                    "Depth, internals and trade-offs in the technologies this role needs, beyond the basics"),
            new DefaultCategory("Coding & Implementation", 30,
                    "Correctness, edge cases, complexity and structure of the code or logic written in the notepad"),
            new DefaultCategory("System Design & Architecture", 15,
                    "Design choices, scalability, reliability and failure handling at the level the role needs"),
            new DefaultCategory("Problem Solving", 15,
                    "Analytical thinking, debugging and how an unfamiliar problem is approached and broken down"),
            new DefaultCategory("Role Suitability", 10,
                    "How well the depth shown matches what this job description and experience level require")
    );

    /** L4, the managerial round (the old behavioural round). */
    private static final List<DefaultCategory> L4_DEFAULTS = List.of(
            new DefaultCategory("Communication", 22,
                    "Clarity, listening, and pitching an explanation at the person hearing it"),
            new DefaultCategory("Ownership", 20,
                    "Taking responsibility for outcomes, including when things went wrong"),
            new DefaultCategory("Teamwork & Collaboration", 18,
                    "Working with others, handling disagreement, and giving credit"),
            new DefaultCategory("Adaptability", 15,
                    "Coping with change, ambiguity and feedback"),
            new DefaultCategory("Role Fit & Motivation", 15,
                    "Why this role, and whether what drives them matches what the job offers"),
            new DefaultCategory("Conflict Handling", 10,
                    "Navigating friction with colleagues, managers or customers")
    );

    private static List<DefaultCategory> defaultsFor(InterviewRound round) {
        return switch (InterviewRound.orDefault(round)) {
            case L3_ADVANCED_TECHNICAL -> L3_DEFAULTS;
            case L4_MANAGERIAL -> L4_DEFAULTS;
            default -> L2_DEFAULTS;
        };
    }

    public EvaluationCategoryFormatter(EvaluationCategoryRepository evaluationCategoryRepository) {
        this.evaluationCategoryRepository = evaluationCategoryRepository;
    }

    /**
     * The categories one round is scored against.
     *
     * <p>Three places to look, in order: the round's own list, the job's shared
     * list, then the platform's defaults for that round. Falling back per list
     * rather than per category is deliberate — weights have to total 100 to mean
     * anything, and merging a round's three categories into the job's seven
     * would produce a set that sums to neither.</p>
     */
    public boolean hasConfiguredCategories(String jobPrefix, InterviewRound round) {
        List<EvaluationCategory> categories = evaluationCategoryRepository.findAllByJobPrefixAndRound(jobPrefix, round);
        if (categories != null && !categories.isEmpty()) return true;
        List<EvaluationCategory> shared = evaluationCategoryRepository.findAllByJobPrefixAndRoundIsNull(jobPrefix);
        return shared != null && !shared.isEmpty();
    }

    /**
     * The skill weightage a job's technical round runs on, or empty when it has none.
     *
     * <p>One rule everywhere: the round's own list when it is a skill weightage, else the job's shared list when that
     * is one, else none. A list is a skill weightage when it names at least one of the job's skills, which tells it
     * from the broad scoring categories ("Technical Skills", "Communication") that are not skills to interview on.
     * Both the questions asked and the scoring read it from here, so they cannot disagree.</p>
     */
    public List<EvaluationCategory> skillWeightage(String jobPrefix, InterviewRound round, List<String> jobSkills) {
        if (jobSkills == null || jobSkills.isEmpty()) {
            return List.of();
        }
        InterviewRound effectiveRound = InterviewRound.orDefault(round);
        List<EvaluationCategory> own = evaluationCategoryRepository.findAllByJobPrefixAndRound(jobPrefix, effectiveRound);
        if (namesAJobSkill(own, jobSkills)) {
            return own;
        }
        List<EvaluationCategory> shared = evaluationCategoryRepository.findAllByJobPrefixAndRoundIsNull(jobPrefix);
        return namesAJobSkill(shared, jobSkills) ? shared : List.of();
    }

    private static boolean namesAJobSkill(List<EvaluationCategory> categories, List<String> jobSkills) {
        return categories != null && categories.stream().anyMatch(c -> c.getCategoryName() != null
                && jobSkills.stream().anyMatch(s -> sameSkill(s, c.getCategoryName())));
    }

    /**
     * What is wrong with a list of category names saved for a technical round or the shared list, or null.
     *
     * <p>The job's skills decide what is asked, so a skill weightage must name every one of them exactly once and
     * nothing else; a round may change the weights, never which skills are asked. A list that names none of the job's
     * skills is not a skill weightage and is not held to this.</p>
     */
    public static String skillWeightageProblem(List<String> names, List<String> jobSkills) {
        if (jobSkills == null || jobSkills.isEmpty() || names == null || names.isEmpty()) {
            return null;
        }
        boolean any = names.stream().anyMatch(n -> jobSkills.stream().anyMatch(s -> sameSkill(s, n)));
        if (!any) {
            return null;
        }
        List<String> missing = jobSkills.stream().filter(s -> names.stream().noneMatch(n -> sameSkill(s, n))).toList();
        List<String> extra = names.stream().filter(n -> jobSkills.stream().noneMatch(s -> sameSkill(s, n))).toList();
        long distinct = names.stream().map(n -> n.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9+#]", ""))
                .distinct().count();
        if (missing.isEmpty() && extra.isEmpty() && distinct == names.size()) {
            return null;
        }
        return "A skill weightage must list every skill of the job exactly once and no others"
                + (missing.isEmpty() ? "" : "; missing: " + String.join(", ", missing))
                + (extra.isEmpty() ? "" : "; not job skills: " + String.join(", ", extra))
                + (distinct == names.size() ? "" : "; a skill is listed twice")
                + ". A round can change the weights, not which skills are asked.";
    }

    /**
     * The skills an interview is to ask about and score: the job's skill weightage when it has one (weight above 0,
     * heaviest first, under the job's own spelling), else the Skills field unchanged.
     */
    public List<String> skillsFor(String jobPrefix, InterviewRound round, List<String> jobSkills) {
        List<EvaluationCategory> weighted = skillWeightage(jobPrefix, round, jobSkills).stream()
                .filter(c -> c.getCategoryName() != null && !c.getCategoryName().isBlank())
                .filter(c -> Double.isFinite(c.getWeight()) && c.getWeight() > 0)
                .sorted((x, y) -> Double.compare(y.getWeight(), x.getWeight()))
                .toList();
        if (weighted.isEmpty()) {
            return jobSkills;
        }
        List<String> skills = new java.util.ArrayList<>();
        for (EvaluationCategory category : weighted) {
            String name = jobSkills.stream().filter(s -> sameSkill(s, category.getCategoryName())).findFirst()
                    .orElse(category.getCategoryName().trim());
            if (skills.stream().noneMatch(s -> sameSkill(s, name))) {
                skills.add(name);
            }
        }
        Map<String, Double> weights = new java.util.HashMap<>();
        for (EvaluationCategory category : weighted) {
            weights.put(WeightedSkills.key(category.getCategoryName()), category.getWeight());
        }
        return new WeightedSkills(skills, weights);
    }

    private static boolean sameSkill(String a, String b) {
        return a != null && b != null
                && a.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9+#]", "")
                        .equals(b.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9+#]", ""));
    }

    public List<EvaluationCategory> getCategories(String jobPrefix, InterviewRound round) {
        InterviewRound effectiveRound = InterviewRound.orDefault(round);

        List<EvaluationCategory> roundSpecific =
                evaluationCategoryRepository.findAllByJobPrefixAndRound(jobPrefix, effectiveRound);
        if (roundSpecific != null && !roundSpecific.isEmpty()) {
            return roundSpecific;
        }

        List<EvaluationCategory> shared =
                evaluationCategoryRepository.findAllByJobPrefixAndRoundIsNull(jobPrefix);
        if (shared != null && !shared.isEmpty()) {
            return shared;
        }

        return defaultsFor(effectiveRound).stream()
                .map(d -> EvaluationCategory.builder()
                        .categoryName(d.name)
                        .weight(d.weight)
                        .description(d.description)
                        .round(effectiveRound)
                        .build())
                .toList();
    }

    /**
     * Build a human-readable category section for the interview START system prompt.
     */
    public String buildStartPromptCategorySection(String jobPrefix, InterviewRound round) {
        List<EvaluationCategory> categories = getCategories(jobPrefix, round);

        StringBuilder sb = new StringBuilder();
        sb.append("## Evaluation Categories & Question Distribution\n");
        sb.append("Distribute your interview questions across these categories proportionally by weight.\n\n");

        for (EvaluationCategory cat : categories) {
            sb.append(String.format("- **%s** (Weight: %.0f%%): %s\n",
                    cat.getCategoryName(),
                    cat.getWeight(),
                    cat.getDescription() != null ? cat.getDescription() : ""));
        }

        sb.append("\nEnsure each category receives at least one question. ");
        sb.append("Higher-weighted categories should receive more questions and deeper follow-ups.");

        return sb.toString();
    }

    /**
     * Build the JSON category template for the evaluation END prompt.
     */
    public String buildEvaluationCategorySection(String jobPrefix, InterviewRound round) {
        List<EvaluationCategory> categories = getCategories(jobPrefix, round);

        // Technical round only: how far the candidate got in each area, and whether their resume showed it. A
        // behavioural round has no levels, so asking for them there would produce invented ones.
        String levelFields = InterviewRound.orDefault(round) == InterviewRound.L2_TECHNICAL
                ? ", \"highestLevel\": \"<NONE | BASIC | INTERMEDIATE | ADVANCED | EXPERT>\", \"mapped\": <true | false>"
                : "";

        StringBuilder sb = new StringBuilder("\"categoryScores\": [\n");
        for (int i = 0; i < categories.size(); i++) {
            EvaluationCategory cat = categories.get(i);
            double weightDecimal = cat.getWeight() / 100.0;
            sb.append(String.format(
                    "        {\"category\": \"%s\", \"score\": <0-10>, \"weight\": %.2f, \"feedback\": \"<2-3 sentences on %s: what was right, where it fell short, how to improve>\", \"questionNumbers\": [<numbers of the questions this score is based on>]%s}",
                    cat.getCategoryName(), weightDecimal, cat.getCategoryName().toLowerCase(), levelFields
            ));
            if (i < categories.size() - 1) sb.append(",");
            sb.append("\n");
        }
        sb.append("    ]");
        return sb.toString();
    }

    private record DefaultCategory(String name, double weight, String description) {}
}
