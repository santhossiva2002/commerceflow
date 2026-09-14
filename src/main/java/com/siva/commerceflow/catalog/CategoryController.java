package com.siva.commerceflow.catalog;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.net.URI;
import java.util.List;
import org.springframework.data.domain.Sort;
import org.springframework.http.*;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/categories")
public class CategoryController {
    private final CategoryRepository categories;
    public CategoryController(CategoryRepository categories) { this.categories = categories; }
    public record Request(@NotBlank @Size(max = 100) String name,
                          @NotBlank @Size(max = 100) @Pattern(regexp = "[a-z0-9]+(-[a-z0-9]+)*") String slug) {}
    public record Response(Long id, String name, String slug) {
        static Response from(Category c) { return new Response(c.getId(), c.getName(), c.getSlug()); }
    }
    @GetMapping
    public List<Response> list() { return categories.findAll(Sort.by("id")).stream().map(Response::from).toList(); }

    @GetMapping("/{id}")
    public Response detail(@PathVariable Long id) {
        return Response.from(categories.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Category not found")));
    }

    @PostMapping
    @Transactional
    public ResponseEntity<Response> create(@Valid @RequestBody Request request) {
        var category = categories.saveAndFlush(new Category(request.name().strip(), request.slug()));
        return ResponseEntity.created(URI.create("/api/v1/categories/" + category.getId())).body(Response.from(category));
    }

    @PutMapping("/{id}")
    @Transactional
    public Response update(@PathVariable Long id, @Valid @RequestBody Request request) {
        var category = categories.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Category not found"));
        if (category.getSlug().equals("uncategorized") && !request.slug().equals("uncategorized"))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The fallback category slug cannot change");
        category.update(request.name().strip(), request.slug());
        return Response.from(categories.saveAndFlush(category));
    }
}
