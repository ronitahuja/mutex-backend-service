package com.mutex.recruiter.repository;

import com.mutex.recruiter.model.RecruiterProject;
import org.springframework.data.mongodb.repository.ReactiveMongoRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;

@Repository
public interface RecruiterProjectRepository extends ReactiveMongoRepository<RecruiterProject, String> {
    Flux<RecruiterProject> findByRecruiterId(String recruiterId);
    Flux<RecruiterProject> findByRecruiterIdAndStatus(String recruiterId, String status);
}
