package app.lad.android;

import java.io.IOException;
import java.time.LocalDate;
import java.util.List;

interface PowerOutageProvider {
    record Choice(String id, String name) {
        @Override public String toString() { return name; }
    }
    String name();
    String region();
    String source();
    PowerSchedule.Day fetch(LocalDate day, String group) throws IOException;
    List<Choice> addresses(List<Choice> path) throws Exception;
    List<String> resolve(List<Choice> path) throws Exception;
}

