package com.mutex.project.repository;

import com.mutex.project.model.Template;
import org.springframework.data.mongodb.repository.ReactiveMongoRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;

@Repository
public interface TemplateRepository extends ReactiveMongoRepository<Template, String> {
    Flux<Template> findByIsActiveTrue();
    Flux<Template> findByCategory(String category);
    Flux<Template> findByDifficulty(String difficulty);
    Flux<Template> findByCategoryAndIsActiveTrue(String category);
    Flux<Template> findByLanguageAndIsActiveTrue(String language);
    Flux<Template> findByTagsContaining(String tag);
    Flux<Template> findByCategoryAndLanguage(String category, String language);
}
