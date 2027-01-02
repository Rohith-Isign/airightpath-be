package com.rightpath.service.learning.practice;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The topics coding practice can be taken on, one at a time.
 *
 * <p>Bank questions come from many places and most carry no topic, so it is read from the wording: the title first,
 * then the problem text. A question that matches nothing is still asked in the overall mix.</p>
 */
public enum CodingTopic {

    // In matching order: "count vowels in a string" is about strings, though it also needs a loop.
    STRINGS("Strings", 4, "reading, counting, reversing, comparing and changing characters and words in strings",
            Set.of("java-strings", "py-strings", "js-strings", "dsa-strings"),
            "strings?|substrings?|palindrom\\w*(?! number)|vowels?|anagrams?|characters?|words?|sentence|letters?|uppercase|lowercase"),
    SORTING("Sorting and searching", 6, "sorting lists, linear search and binary search",
            Set.of("dsa-sorting-searching"), "sort\\w*|binary search|search\\w*|kth"),
    COLLECTIONS("Lists, maps and sets", 7, "counting and grouping with maps, removing duplicates with sets, stacks and queues",
            Set.of("java-collections", "py-dicts", "cpp-map-set", "dsa-hashing", "dsa-stack-queue"),
            "hash\\w*|maps?|sets?|stacks?|queues?|dictionar\\w+|frequenc\\w+|duplicates?|parenthes[ei]s|brackets?|two sum"),
    ARRAYS("Arrays", 3, "reading an array, sums, largest and smallest values, reversing, rotating and simple 2D arrays",
            Set.of("java-arrays", "py-lists", "js-arrays", "cpp-arrays", "cpp-vector", "dsa-arrays", "dsa-two-pointers",
                    "dsa-sliding-window"),
            "arrays?|subarrays?|matri(x|ces)|elements?|list of (numbers|integers)"),
    FUNCTIONS("Functions and recursion", 5, "writing small functions with parameters and return values, and simple recursion",
            Set.of("java-methods", "java-recursion", "py-functions", "py-recursion", "js-functions", "js-recursion",
                    "cpp-functions", "cpp-recursion", "dsa-recursion"),
            "functions?|methods?|recurs\\w+|hanoi"),
    LOOPS("Loops", 2, "for and while loops: counting, sums, tables, digits of a number, primes, factorial and patterns",
            Set.of("java-loops", "py-loops", "js-loops", "cpp-loops", "dsa-number-logic"),
            "loops?|factorial|fibonacci|primes?|digits?|armstrong|patterns?|multiplication table|palindrome number|reverse (a |the )?number|sum of (the )?first|pyramid|triangle pattern|gcd|hcf|lcm|perfect number"),
    IF_ELSE("If / else", 1, "decisions with if, else if, else and switch: comparing values, ranges, grades and simple rules",
            Set.of("java-conditions", "py-conditions", "js-conditions", "cpp-conditions"),
            "if[- ]else|conditions?|conditional|switch|leap year|even or odd|odd or even|(largest|greatest|maximum) of (two|three)|positive or negative|grades?|eligib\\w+|discount|ticket|triangle");

    private final String title;
    private final int order;
    private final String focus;
    private final Set<String> chapters;
    private final Pattern words;

    CodingTopic(String title, int order, String focus, Set<String> chapters, String words) {
        this.title = title;
        this.order = order;
        this.focus = focus;
        this.chapters = chapters;
        this.words = Pattern.compile("\\b(" + words + ")\\b");
    }

    public String title() {
        return title;
    }

    /** Where it sits on the learning path, easiest first. */
    public int order() {
        return order;
    }

    /** Whether a practice-hub chapter teaches this topic. */
    boolean covers(String chapterKey) {
        return chapters.contains(chapterKey);
    }

    /** What the question writer is asked for. */
    PracticeCatalog.Topic asChapter() {
        return new PracticeCatalog.Topic("practice-" + name().toLowerCase(Locale.ROOT), title,
                order <= 4 ? PracticeCatalog.Level.BASIC : PracticeCatalog.Level.INTERMEDIATE, focus);
    }

    /** The topic with this name; null when there is none. */
    public static CodingTopic named(String name) {
        for (CodingTopic t : values()) {
            if (name != null && t.name().equalsIgnoreCase(name.trim())) {
                return t;
            }
        }
        return null;
    }

    static CodingTopic ofChapter(String chapterKey) {
        for (CodingTopic t : values()) {
            if (t.covers(chapterKey)) {
                return t;
            }
        }
        return null;
    }

    /** @param tag the topic stored on the question, if any; null when the topic cannot be told */
    public static CodingTopic of(String tag, String title, String text) {
        CodingTopic stored = named(tag);
        if (stored != null) {
            return stored;
        }
        for (String part : new String[] { title, tag }) {
            String lower = part == null ? "" : part.toLowerCase(Locale.ROOT);
            for (CodingTopic t : values()) {
                if (t.words.matcher(lower).find()) {
                    return t;
                }
            }
        }
        // The text can name several in passing ("print the string YES"): the one it speaks of most.
        String lower = text == null ? "" : text.toLowerCase(Locale.ROOT);
        CodingTopic most = null;
        long hits = 0;
        for (CodingTopic t : values()) {
            long n = t.words.matcher(lower).results().count();
            if (n > hits) {
                most = t;
                hits = n;
            }
        }
        return most;
    }
}
