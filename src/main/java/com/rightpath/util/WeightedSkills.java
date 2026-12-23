package com.rightpath.util;

import java.util.AbstractList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The skills an interview is to ask about, in the order to ask them, carrying the weight the job gave each.
 *
 * <p>It is an ordinary list of names, so everything that takes the job's skills works unchanged; the code that shares
 * out the interview's questions asks it for each skill's weight, so the skills the job cares most about get the most
 * questions, and the score (which uses the same weights) rests on more evidence for them. A plain list of names has no
 * weights and the questions are shared evenly.</p>
 */
public final class WeightedSkills extends AbstractList<String> {

    private final List<String> skills;
    private final Map<String, Double> weights;

    public WeightedSkills(List<String> skills, Map<String, Double> weightsByKey) {
        this.skills = List.copyOf(skills);
        this.weights = Map.copyOf(weightsByKey);
    }

    public static String key(String skill) {
        return skill == null ? "" : skill.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9+#]", "");
    }

    /** The same weights over a different order (the resume decides who is asked first). */
    public WeightedSkills reordered(List<String> order) {
        return new WeightedSkills(order, weights);
    }

    /** A skill's weight, or 0 when it has none. */
    public double weightOf(String skill) {
        return weights.getOrDefault(key(skill), 0.0);
    }

    /** A skill's weight in a list of skills, or null when the list carries none (an even split then applies). */
    public static Double weightIn(List<String> skills, String skill) {
        return skills instanceof WeightedSkills w && w.sum() > 0 ? Double.valueOf(w.weightOf(skill)) : null;
    }

    double sum() {
        double total = 0;
        for (String skill : skills) {
            total += weightOf(skill);
        }
        return total;
    }

    /** Weights by skill name, for a list that has them. */
    public static Map<String, Double> weightsOf(List<String> skills) {
        Map<String, Double> map = new HashMap<>();
        if (skills instanceof WeightedSkills w) {
            for (String skill : w.skills) {
                map.put(skill, w.weightOf(skill));
            }
        }
        return map;
    }

    @Override
    public String get(int index) {
        return skills.get(index);
    }

    @Override
    public int size() {
        return skills.size();
    }
}
