# API contract

The public API is defined in openapi.json before controller implementation.

Contract rules:

- Public models never expose persistence entities or external engine DTOs.
- Error responses use application/problem+json and stable machine-readable codes.
- Cancellation, sharing and worker credentials are separate capabilities.
- Changes are reviewed for backward compatibility before implementation.
