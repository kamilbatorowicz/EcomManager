package pl.ecommanager.jobs.persistence;

import java.util.List;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import pl.ecommanager.jobs.model.JobType;

public interface SyncExecutionRepository extends JpaRepository<SyncExecution, Long> {
    List<SyncExecution> findByJobTypeOrderByIdDesc(JobType jobType, Pageable pageable);
}
