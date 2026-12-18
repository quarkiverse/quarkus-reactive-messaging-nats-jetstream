# Channels and datasources are discovered at build time

The extensions register one CDI bean per connector channel (and per concurrency slot) and one `Client` bean per datasource, and they find the names by scanning configuration property names during the Quarkus build. A channel or datasource that only appears in runtime configuration (Kubernetes config maps, `-D` flags, environment-only profiles) therefore has no bean and fails startup. We accept this because build-time bean registration is the Quarkus norm, it keeps startup fast and native-image friendly, and a runtime fallback would mean a second, unmanaged code path for processors and clients. Startup must fail with a message that names the missing channel or datasource and explains that it has to be known at build time.

## Considered Options

- **Runtime fallback to unmanaged processors/clients**: once promised in a Javadoc but never implemented; rejected because it duplicates lifecycle, health and shutdown handling outside CDI.
- **Register beans for every name seen at runtime via a programmatic lookup**: rejected because synthetic beans cannot be added after the build.
