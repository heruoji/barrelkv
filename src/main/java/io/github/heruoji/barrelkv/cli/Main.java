package io.github.heruoji.barrelkv.cli;

import io.github.heruoji.barrelkv.core.BarrelKv;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Optional;
import java.util.Set;

public final class Main {

    private static final long DEFAULT_MAX_FILE_SIZE_BYTES = 10L * 1024 * 1024;
    private static final Set<String> EXIT_COMMANDS = Set.of("exit", "quit");

    public static void main(String[] args) throws IOException {
        Path directory = args.length >= 1 ? Path.of(args[0]) : Path.of("barrelkv-data");
        long maxFileSizeBytes = args.length >= 2 ? Long.parseLong(args[1]) : DEFAULT_MAX_FILE_SIZE_BYTES;

        BarrelKv db = new BarrelKv(directory, maxFileSizeBytes);
        Runtime.getRuntime().addShutdownHook(new Thread(db::close));

        System.out.println("barrelkv CLI - data dir: " + directory.toAbsolutePath());
        printHelp();

        try (BufferedReader reader = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                String trimmed = line.trim();
                if (EXIT_COMMANDS.contains(trimmed)) {
                    break;
                }
                handle(db, trimmed);
            }
        }
    }

    private static void handle(BarrelKv db, String line) {
        if (line.isEmpty()) {
            return;
        }
        String[] parts = line.split("\\s+", 3);
        switch (parts[0]) {
            case "put" -> {
                if (parts.length < 3) {
                    System.out.println("usage: put <key> <value>");
                } else {
                    db.put(parts[1], parts[2]);
                    System.out.println("OK");
                }
            }
            case "get" -> {
                if (parts.length < 2) {
                    System.out.println("usage: get <key>");
                } else {
                    Optional<String> value = db.get(parts[1]);
                    System.out.println(value.orElse("(not found)"));
                }
            }
            case "delete" -> {
                if (parts.length < 2) {
                    System.out.println("usage: delete <key>");
                } else {
                    db.delete(parts[1]);
                    System.out.println("OK");
                }
            }
            case "compact" -> {
                db.compact();
                System.out.println("OK");
            }
            case "help" -> printHelp();
            default -> System.out.println("unknown command: " + parts[0] + " (type 'help')");
        }
    }

    private static void printHelp() {
        System.out.println("commands: put <key> <value> | get <key> | delete <key> | compact | help | exit");
    }
}
