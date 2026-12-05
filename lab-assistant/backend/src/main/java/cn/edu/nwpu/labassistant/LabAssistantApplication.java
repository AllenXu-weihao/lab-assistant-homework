package cn.edu.nwpu.labassistant;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
@MapperScan("cn.edu.nwpu.labassistant.infrastructure.mapper")
public class LabAssistantApplication {

    public static void main(String[] args) {
        SpringApplication.run(LabAssistantApplication.class, args);
    }
}
