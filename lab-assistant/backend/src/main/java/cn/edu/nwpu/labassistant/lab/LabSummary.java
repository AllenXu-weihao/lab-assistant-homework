package cn.edu.nwpu.labassistant.lab;

public record LabSummary(
        String labCode,
        String name,
        int capacity,
        String equipmentDesc,
        String status
) {
}
