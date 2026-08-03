# Fix templates

Versioned fix templates will be grouped by stack and target file. Templates are data,
not executable mutations: SiteProbe emits patches and instructions but never changes
the scanned target.

Initial supported families are Next.js, Spring Boot, Nginx and Apache, followed by
Vercel and Cloudflare deployment instructions.
