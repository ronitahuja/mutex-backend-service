# Backend Design Standards

## REST API Naming Conventions
- Pattern: `/api/{domain}/{resource}`
- Use `kebab-case` for multi-word paths.

## JSON Payload Standards
- All responses must be wrapped in an `ApiResponse<T>` object:
  ```json
  {
    "success": boolean,
    "message": string,
    "data": T | null
  }
  ```
- Use `camelCase` for all field naming.

## HTTP Methods
- `GET`: For reading/fetching data.
- `POST`: For creating resources or executing actions.
- `PUT`: For full updates.
- `DELETE`: For resource removal.

## Authentication
- Endpoints expecting authorization must look for the header:
  `Authorization: Bearer <token>`

## Error Response Format
- Errors should adhere to the global structure:
  ```json
  {
    "success": false,
    "message": "error description",
    "data": null
  }
  ```

## Validation
- Apply `@Valid` on request bodies in controllers.
- Use field-level constraints (e.g., `@NotBlank`, `@NotNull`, `@Email`) in DTOs.

## DTO Naming
- Input payloads: `*Request` (e.g., `LoginRequest`)
- Output payloads: `*Response` (e.g., `LoginResponse`)

## WebSocket Message Format
- **Terminal PTY**: Raw binary.
- **Screen Streaming Metadata**: JSON.

## API Documentation
- Handled by SpringDoc OpenAPI.
- UI available at `/swagger-ui.html`.
