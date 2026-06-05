package com.mutex.project.service;

import com.mutex.project.model.Template;
import com.mutex.project.repository.TemplateRepository;
import com.mutex.common.exception.ApiException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Service
@RequiredArgsConstructor
@Slf4j
public class TemplateService {
    private final TemplateRepository templateRepository;

    public Flux<Template> getAllTemplates() {
        return templateRepository.findByIsActiveTrue()
            .sort((a, b) -> Integer.compare(a.getOrder(), b.getOrder()));
    }

    public Flux<Template> getAllTemplatesIncludingInactive() {
        return templateRepository.findAll()
            .sort((a, b) -> Integer.compare(a.getOrder(), b.getOrder()));
    }

    public Mono<Void> deleteTemplate(String id) {
        return templateRepository.deleteById(id);
    }

    public Flux<Template> getTemplatesByCategory(String category) {
        return templateRepository.findByCategoryAndIsActiveTrue(category);
    }

    public Flux<Template> getTemplatesByLanguage(String language) {
        return templateRepository.findByLanguageAndIsActiveTrue(language);
    }

    public Flux<Template> getTemplatesByFilter(String category, String language, String difficulty) {
        if (category != null && language != null) {
            return templateRepository.findByCategoryAndLanguage(category, language)
                .filter(t -> t.isActive())
                .filter(t -> difficulty == null || difficulty.equals(t.getDifficulty()));
        } else if (category != null) {
            return templateRepository.findByCategoryAndIsActiveTrue(category)
                .filter(t -> difficulty == null || difficulty.equals(t.getDifficulty()));
        } else if (language != null) {
            return templateRepository.findByLanguageAndIsActiveTrue(language)
                .filter(t -> difficulty == null || difficulty.equals(t.getDifficulty()));
        } else if (difficulty != null) {
            return templateRepository.findByIsActiveTrue()
                .filter(t -> difficulty.equals(t.getDifficulty()));
        }
        return getAllTemplates();
    }

    public Mono<Template> getTemplateById(String id) {
        return templateRepository.findById(id)
            .switchIfEmpty(Mono.error(ApiException.notFound("Template not found: " + id)));
    }

    public Mono<Template> saveTemplate(Template template) {
        return templateRepository.save(template);
    }
}
