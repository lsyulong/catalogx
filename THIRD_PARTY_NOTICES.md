# Third-party attribution

CatalogX product licensing remains undecided. This document does not grant a license to CatalogX code.

The candidate distribution includes resolved dependency JARs with their embedded notices, and a generated `dependency-inventory.json` covering Maven and npm coordinates and available license metadata. Missing or inherited licenses require review before public distribution. The inventory is not a substitute for the dependency's LICENSE and NOTICE files.

Gravitino and SwanLake run as separate services. Their release images, code, API schemas and deployment assets remain subject to the licenses and attribution of their respective projects. Pinned upstream API inputs and source attribution are recorded under `contracts/upstream/gravitino` and in the generated Gravitino management manifest.

Frontend runtime dependencies include React, Ant Design, React Router, TanStack Query, CodeMirror and SQL Formatter. Their exact versions and registry license metadata are collected from `apps/web/package-lock.json`; the authoring/build tools are identified separately in the inventory.

The optional Lance worker includes Lance Java and its native libraries. Review the worker's resolved dependencies and embedded licenses separately when distributing its image.

Release preparation must preserve applicable dependency copyright, LICENSE and NOTICE files, resolve unknown inventory entries, and make an explicit CatalogX product-license decision. No release tool publishes packages or uploads source.
