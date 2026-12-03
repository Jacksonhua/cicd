package com.local.cicd.pipeline;

import com.local.cicd.build.StageType;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Component;

@Component
public class StageRegistry {

    private final Map<StageType, Stage> stages = new EnumMap<>(StageType.class);

    public StageRegistry(List<Stage> implementations) {
        for (Stage stage : implementations) {
            Stage previous = stages.put(stage.type(), stage);
            if (previous != null) {
                throw new IllegalStateException("重复的阶段实现: " + stage.type());
            }
        }
    }

    public Optional<Stage> find(StageType type) {
        return Optional.ofNullable(stages.get(type));
    }

    public List<StageType> implemented() {
        return List.copyOf(stages.keySet());
    }
}
