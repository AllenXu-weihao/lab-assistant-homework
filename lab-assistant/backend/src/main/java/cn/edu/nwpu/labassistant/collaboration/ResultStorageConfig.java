package cn.edu.nwpu.labassistant.collaboration;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class ResultStorageConfig {

    @Bean
    ResultStorage resultStorage(
            @Value("${lab.results-dir:data/results}") String directory,
            @Value("${lab.results-git-remote:}") String remote,
            @Value("${lab.results-git-branch:main}") String branch) {
        return new GitResultStorage(directory, remote, branch);
    }
}
