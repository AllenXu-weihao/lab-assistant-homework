package cn.edu.nwpu.labassistant.agentchat;

import java.util.ArrayList;
import java.util.List;

public class ChatMemory {

    public String intent;
    public String date;
    public String start;
    public Integer hours;
    public Integer people;
    public String labCode;
    public String reservationNo;
    public String description;
    public List<Turn> turns = new ArrayList<>();

    public static class Turn {
        public String role;
        public String text;

        public Turn() {
        }

        public Turn(String role, String text) {
            this.role = role;
            this.text = text;
        }
    }

    public List<Turn> turnsOrEmpty() {
        if (turns == null || turns.isEmpty()) {
            return List.of();
        }
        return List.copyOf(turns);
    }

    public void appendTurn(String role, String text) {
        if (turns == null) {
            turns = new ArrayList<>();
        }
        String clipped = TraceScrubber.clip(text, 800);
        if (clipped == null || clipped.isBlank()) {
            return;
        }
        turns.add(new Turn(role, clipped));
        while (turns.size() > 8) {
            turns.remove(0);
        }
    }

    public void clearSlots() {
        date = null;
        start = null;
        hours = null;
        people = null;
        labCode = null;
        reservationNo = null;
        description = null;
    }

    public void apply(UtteranceParser.Parsed parsed) {
        if (parsed.intent() != null) {
            intent = parsed.intent().name();
        }
        if (parsed.date() != null) {
            date = parsed.date().toString();
        }
        if (parsed.start() != null) {
            start = parsed.start().toString();
        }
        if (parsed.hours() != null) {
            hours = parsed.hours();
        }
        if (parsed.people() != null) {
            people = parsed.people();
        }
        if (parsed.ambiguousLab()) {
            labCode = null;
        } else if (parsed.labCode() != null) {
            labCode = parsed.labCode();
        }
        if (parsed.reservationNo() != null) {
            reservationNo = parsed.reservationNo();
        }
        if (parsed.description() != null) {
            description = TraceScrubber.scrub(parsed.description());
        }
    }

    public UtteranceParser.Intent intent() {
        if (intent == null || intent.isBlank()) {
            return null;
        }
        try {
            return UtteranceParser.Intent.valueOf(intent);
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }
}
