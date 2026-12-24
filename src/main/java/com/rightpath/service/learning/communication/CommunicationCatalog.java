package com.rightpath.service.learning.communication;

import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * The communication syllabus: the four skills employers judge (Listening,
 * Speaking, Reading, Writing), quick Assessments and a full Exam, each with
 * curated exercise types from Beginner to Advanced. Content inside an exercise is
 * written by the AI per attempt; the exercise types and their order are fixed
 * here so every candidate walks the same path and keys stay stable.
 */
public final class CommunicationCatalog {

    private CommunicationCatalog() {
    }

    public enum Skill {
        LISTENING("Listening"), SPEAKING("Speaking"), READING("Reading"), WRITING("Writing"),
        ASSESSMENT("Assessments"), EXAM("Exams");

        private final String title;

        Skill(String title) {
            this.title = title;
        }

        public String title() {
            return title;
        }

        /** The four skills progress is reported on. */
        public boolean isLsrw() {
            return this == LISTENING || this == SPEAKING || this == READING || this == WRITING;
        }
    }

    public enum Level {
        BEGINNER, INTERMEDIATE, ADVANCED
    }

    /**
     * @param key         stable id stored with attempts
     * @param levels      levels the exercise is offered at
     * @param focus       what the AI must write; sent to the model
     */
    public record TaskType(String key, Skill skill, List<Level> levels, String title, String description,
            String focus) {
    }

    private static final List<Level> ALL = List.of(Level.BEGINNER, Level.INTERMEDIATE, Level.ADVANCED);

    private static TaskType t(String key, Skill skill, Level level, String title, String description, String focus) {
        return new TaskType(key, skill, List.of(level), title, description, focus);
    }

    private static TaskType any(String key, Skill skill, String title, String description, String focus) {
        return new TaskType(key, skill, ALL, title, description, focus);
    }

    public static final List<TaskType> TASKS = List.of(
            // Listening: the passage is read aloud by the browser; questions follow.
            t("lis-daily", Skill.LISTENING, Level.BEGINNER, "Everyday conversations",
                    "Short, slow dialogues about daily life.",
                    "a short everyday dialogue between two people (shopping, travel, college, food)"),
            t("lis-announce", Skill.LISTENING, Level.BEGINNER, "Announcements and instructions",
                    "Follow simple instructions and announcements.",
                    "a public announcement or a set of simple instructions"),
            t("lis-meeting", Skill.LISTENING, Level.INTERMEDIATE, "Team meeting",
                    "Catch decisions, owners and deadlines from a stand-up.",
                    "a software team stand-up or planning meeting with decisions, owners and deadlines"),
            t("lis-call", Skill.LISTENING, Level.INTERMEDIATE, "Phone call with a client",
                    "Understand a request and its details on a call.",
                    "a phone call where a client explains a problem or request with specific details"),
            t("lis-interview", Skill.LISTENING, Level.ADVANCED, "Job interview conversation",
                    "Follow an interviewer's questions and a candidate's answers.",
                    "a job interview conversation with follow-up questions"),
            t("lis-talk", Skill.LISTENING, Level.ADVANCED, "Short tech talk",
                    "Grasp the main idea and details of a talk.",
                    "a short talk explaining a technology trend, with an argument and examples"),

            // Reading
            t("read-notice", Skill.READING, Level.BEGINNER, "Notices and short messages",
                    "Find key facts in short texts.", "a notice, poster or short message with dates, places and rules"),
            t("read-story", Skill.READING, Level.BEGINNER, "Short story",
                    "Follow events in a simple story.", "a simple short story with a clear sequence of events"),
            t("read-email", Skill.READING, Level.INTERMEDIATE, "Workplace email and memo",
                    "Understand requests, tone and next steps.", "a workplace email or memo with requests and next steps"),
            t("read-article", Skill.READING, Level.INTERMEDIATE, "News-style article",
                    "Main idea, details and vocabulary in context.", "a news-style article on education, jobs or technology"),
            t("read-tech", Skill.READING, Level.ADVANCED, "Technology article",
                    "Dense ideas, inference and author's purpose.", "an explanatory article on a technical topic"),
            t("read-opinion", Skill.READING, Level.ADVANCED, "Opinion piece",
                    "Arguments, assumptions and tone.", "an opinion piece that argues one side with evidence"),

            // Speaking: the candidate speaks; the transcript is evaluated.
            t("speak-intro", Skill.SPEAKING, Level.BEGINNER, "Introduce yourself",
                    "The \"tell me about yourself\" answer every interview starts with.",
                    "introducing yourself: education, skills, projects and goals"),
            t("speak-routine", Skill.SPEAKING, Level.BEGINNER, "Describe your daily routine",
                    "Speak in simple, correct sentences.", "describing your daily routine or a typical day at college"),
            t("speak-place", Skill.SPEAKING, Level.BEGINNER, "Your hometown or college",
                    "Describe a place clearly.", "describing your hometown or your college"),
            t("speak-project", Skill.SPEAKING, Level.INTERMEDIATE, "Explain your project",
                    "Problem, your role, tech stack and result.", "explaining your final-year or best project"),
            t("speak-challenge", Skill.SPEAKING, Level.INTERMEDIATE, "A challenge you solved",
                    "Tell a story with the STAR method.", "a challenge or failure and how you handled it (STAR)"),
            t("speak-hire", Skill.SPEAKING, Level.INTERMEDIATE, "Why should we hire you?",
                    "Make your case confidently.", "why the company should hire you for a developer role"),
            t("speak-opinion", Skill.SPEAKING, Level.ADVANCED, "Give and defend an opinion",
                    "Take a side, give reasons and examples.", "an opinion on a debatable workplace or technology topic"),
            t("speak-explain", Skill.SPEAKING, Level.ADVANCED, "Explain a technical idea simply",
                    "Explain to a non-technical person.", "explaining a technical concept to a non-technical person"),
            t("speak-tough", Skill.SPEAKING, Level.ADVANCED, "Handle a tough interview question",
                    "Stay calm and structured under pressure.", "a tough HR or managerial interview question"),

            // Writing: evaluated for grammar, structure, tone and task.
            t("write-leave", Skill.WRITING, Level.BEGINNER, "Leave request email",
                    "A short, polite workplace email.", "an email asking your manager for leave"),
            t("write-about", Skill.WRITING, Level.BEGINNER, "A paragraph about yourself",
                    "Clear, correct sentences about you.", "a paragraph introducing yourself for a profile"),
            t("write-followup", Skill.WRITING, Level.INTERMEDIATE, "Follow-up email after an interview",
                    "Professional tone and structure.", "a thank-you and follow-up email after an interview"),
            t("write-project", Skill.WRITING, Level.INTERMEDIATE, "Project summary",
                    "Describe a project for a resume or portfolio.", "a summary of a software project for a portfolio"),
            t("write-essay", Skill.WRITING, Level.ADVANCED, "Short essay",
                    "Argue a point with structure.", "a short essay on a technology or career topic"),
            t("write-escalation", Skill.WRITING, Level.ADVANCED, "Formal escalation email",
                    "Firm, polite and clear under pressure.", "a formal email escalating a delayed issue to a senior manager"),

            // Assessments: quick graded tests, any level.
            any("asmt-grammar", Skill.ASSESSMENT, "Grammar", "Tenses, articles, prepositions, agreement.",
                    "English grammar: tenses, articles, prepositions, subject-verb agreement, conditionals"),
            any("asmt-vocab", Skill.ASSESSMENT, "Vocabulary", "Synonyms, antonyms and words in context.",
                    "vocabulary: synonyms, antonyms, one-word substitutes, words in context"),
            any("asmt-correction", Skill.ASSESSMENT, "Sentence correction", "Spot and fix the error.",
                    "sentence correction and error spotting as asked in placement tests"),
            any("asmt-verbal", Skill.ASSESSMENT, "Verbal ability", "Placement-test style verbal questions.",
                    "verbal ability: sentence completion, para jumbles, idioms, reading inference"),

            // Exam: one of each, graded together.
            any("exam-lsrw", Skill.EXAM, "Full communication exam",
                    "Listening, reading, grammar, writing and speaking in one sitting, with a CEFR level.",
                    "a balanced exam across all four skills"));

    public static Optional<TaskType> task(String key) {
        return TASKS.stream().filter(t -> t.key().equals(key)).findFirst();
    }

    public static Optional<Skill> skill(String value) {
        try {
            return Optional.of(Skill.valueOf(value.trim().toUpperCase(Locale.ROOT)));
        } catch (RuntimeException e) {
            return Optional.empty();
        }
    }

    public static Optional<Level> level(String value) {
        try {
            return Optional.of(Level.valueOf(value.trim().toUpperCase(Locale.ROOT)));
        } catch (RuntimeException e) {
            return Optional.empty();
        }
    }

    /** The Common European Framework level for a 0-100 score, the scale employers and trainers recognise. */
    public static String cefr(Integer score) {
        if (score == null) {
            return null;
        }
        if (score < 35) {
            return "A1";
        }
        if (score < 50) {
            return "A2";
        }
        if (score < 65) {
            return "B1";
        }
        if (score < 80) {
            return "B2";
        }
        return score < 90 ? "C1" : "C2";
    }
}
