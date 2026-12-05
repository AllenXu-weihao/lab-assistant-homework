package cn.edu.nwpu.labassistant.web;

import cn.edu.nwpu.labassistant.infrastructure.mapper.LabMapper;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api")
public class HealthController {

    private final LabMapper labMapper;

    public HealthController(LabMapper labMapper) {
        this.labMapper = labMapper;
    }

    @GetMapping("/health")
    public Map<String, Object> health() {
        var labs = labMapper.findAll();
        return Map.of(
                "status", "UP",
                "database", "lab_assistant",
                "labCount", labs.size(),
                "labs", labs
        );
    }
}
