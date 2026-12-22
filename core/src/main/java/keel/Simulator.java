package keel;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * Synthetic payments for training. Honest customers also do suspicious things (rent to someone new,
 * late payments, shops that collect from many, people who pass money straight on), otherwise any model
 * would look perfect. Features come from the same {@link Features} class used for live payments.
 */
public final class Simulator {
    record Planned(long from, long to, long amount, Instant at, boolean fraud) {}

    public static void main(String[] args) throws IOException {
        var random = new Random(7);
        Instant start = Instant.parse("2026-01-01T00:00:00Z");
        int customers = 1500, days = 90;
        var opened = new HashMap<Long, Instant>();
        var usual = new HashMap<Long, Double>();
        for (long i = 0; i < customers + 100; i++) {
            opened.put(i, start.minus(Duration.ofDays(10 + random.nextInt(900))));
            usual.put(i, Math.exp(11.2 + 0.8 * random.nextGaussian()));
        }
        var plan = new ArrayList<Planned>();
        for (long c = 0; c < customers; c++) {
            long[] friends = random.longs(8, 0, customers + 100).toArray();
            for (int day = 0; day < days; day++) {
                if (random.nextDouble() < 0.45) {
                    long to = random.nextDouble() < 0.85 ? friends[random.nextInt(8)] : random.nextInt(customers + 100);
                    plan.add(new Planned(c, to, amount(random, usual.get(c), 0.3, 2), moment(random, start, day, 0.03), false));
                }
                if (random.nextDouble() < 0.01)
                    plan.add(new Planned(c, random.nextInt(customers), amount(random, usual.get(c), 4, 25),
                            moment(random, start, day, 0.05), false));
                if (random.nextDouble() < 0.008) { // settling up after a trip: an honest burst
                    Instant at = moment(random, start, day, 0.2);
                    for (int n = 0; n < 3 + random.nextInt(6); n++)
                        plan.add(new Planned(c, friends[random.nextInt(8)], amount(random, usual.get(c), 0.2, 2),
                                at.plusSeconds(240L * n), false));
                }
            }
        }
        long next = customers + 100;
        for (int i = 0; i < 60; i++) { // honest new accounts, some of which pass money straight on
            long account = next++;
            int day = 1 + random.nextInt(days - 3);
            opened.put(account, start.plus(Duration.ofDays(day)));
            long payer = random.nextInt(customers);
            Instant at = moment(random, start, day + 1, 0.05);
            long value = amount(random, usual.get(payer), 0.5, 4);
            plan.add(new Planned(payer, account, value, at, false));
            usual.put(account, (double) value);
            if (i % 3 == 0) plan.add(new Planned(account, random.nextInt(customers), value, at.plusSeconds(3600), false));
        }
        for (int i = 0; i < 150; i++) { // account takeover, often through a mule that forwards the money
            long victim = random.nextInt(customers);
            int day = 5 + random.nextInt(days - 6);
            long mule = next++, boss = next++;
            opened.put(mule, start.plus(Duration.ofDays(day - random.nextInt(30))));
            opened.put(boss, start.minus(Duration.ofDays(40)));
            usual.put(mule, usual.get(victim));
            Instant at = moment(random, start, day, 0.4);
            for (int n = 0; n < 1 + random.nextInt(4); n++) {
                at = at.plusSeconds(120 + random.nextInt(400));
                long value = amount(random, usual.get(victim), 1.5, 15);
                plan.add(new Planned(victim, mule, value, at, true));
                if (random.nextDouble() < 0.7)
                    plan.add(new Planned(mule, boss, (long) (value * 0.95), at.plusSeconds(60), true));
            }
        }
        for (int i = 0; i < 25; i++) { // scams: many victims, one collector
            int day = 5 + random.nextInt(days - 6);
            long collector = next++;
            opened.put(collector, start.plus(Duration.ofDays(day - random.nextInt(15))));
            Instant at = moment(random, start, day, 0.05);
            for (int n = 0; n < 5 + random.nextInt(9); n++) {
                long victim = random.nextInt(customers);
                at = at.plusSeconds(300 + random.nextInt(1800));
                plan.add(new Planned(victim, collector, amount(random, usual.get(victim), 0.6, 5), at, true));
            }
        }
        plan.sort(Comparator.comparing(Planned::at));
        write(Path.of(args[0]), start, plan, opened, usual, random);
    }

    private static void write(Path out, Instant start, List<Planned> plan, Map<Long, Instant> opened,
                              Map<Long, Double> usual, Random random) throws IOException {
        var balance = new HashMap<Long, Long>();
        var sent = new HashMap<Long, List<Features.Past>>();
        var received = new HashMap<Long, List<Features.Past>>();
        var paid = new java.util.HashSet<String>();
        var csv = new StringBuilder();
        for (Planned p : plan) {
            if (p.from() == p.to()) continue;
            long have = balance.computeIfAbsent(p.from(),
                    k -> (long) (usual.getOrDefault(k, 80_000.0) * (15 + random.nextInt(45))));
            long value = Math.max(100, p.amount());
            if (have < value) {
                if (p.fraud()) value = have; // thieves take what is there
                else have += (long) (usual.getOrDefault(p.from(), 80_000.0) * 40); // salary
            }
            if (value < 100) continue;
            var mine = sent.computeIfAbsent(p.from(), k -> new ArrayList<>());
            var features = Features.of(new Features.Context(p.from(), value, have, p.at(), opened.get(p.to()),
                    since(mine, p.at(), 24 * 30),
                    since(mine, p.at(), 1).size(),
                    since(received.getOrDefault(p.to(), List.of()), p.at(), 24),
                    since(sent.getOrDefault(p.to(), List.of()), p.at(), 24),
                    paid.contains(p.from() + ">" + p.to())));
            if (csv.isEmpty()) csv.append("day,amount_paise,fraud,").append(String.join(",", features.keySet())).append('\n');
            csv.append(Duration.between(start, p.at()).toDays()).append(',').append(value).append(',')
                    .append(p.fraud() ? 1 : 0);
            features.values().forEach(v -> csv.append(',').append(v));
            csv.append('\n');
            balance.put(p.from(), have - value);
            balance.merge(p.to(), value, Long::sum);
            mine.add(new Features.Past(p.to(), value, p.at()));
            received.computeIfAbsent(p.to(), k -> new ArrayList<>()).add(new Features.Past(p.from(), value, p.at()));
            paid.add(p.from() + ">" + p.to());
        }
        Files.createDirectories(out.getParent());
        Files.writeString(out, csv);
        System.out.println("wrote " + out);
    }

    private static List<Features.Past> since(List<Features.Past> list, Instant at, int hours) {
        Instant from = at.minus(Duration.ofHours(hours));
        return list.stream().filter(p -> !p.at().isBefore(from) && p.at().isBefore(at)).toList();
    }

    private static long amount(Random random, double usual, double low, double high) {
        return (long) (usual * (low + random.nextDouble() * (high - low)));
    }

    private static Instant moment(Random random, Instant start, int day, double night) {
        // Hours are UTC; 18:30 to 23:30 UTC is midnight to 5am in India.
        double hour = random.nextDouble() < night ? 18.5 + random.nextDouble() * 5 : 1.5 + random.nextDouble() * 16.5;
        return start.plus(Duration.ofDays(day)).plusSeconds((long) (hour * 3600));
    }
}
