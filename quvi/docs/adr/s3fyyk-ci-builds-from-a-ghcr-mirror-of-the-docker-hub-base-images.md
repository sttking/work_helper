# s3fyyk. CI builds from a ghcr mirror of the Docker Hub base images — Decision Record

> Date: 2026-11-23
> Decision: the images CI builds `FROM` — `maven:3.9-eclipse-temurin-17`, `eclipse-temurin:17-jre`, `node:20-alpine` — are
>   copied every week to `ghcr.io/daquv-core/mirror/<name>:<tag>`, and CI passes `--build-arg BASE_REGISTRY=…/mirror` to
>   the Dockerfiles when the mirror holds all of them. Without it, and for every build outside CI, the Dockerfiles take
>   Docker Hub as before.
> Rejected: pinning the bases by digest — it stops the JRE and Maven image from taking their security updates until
>   someone edits a line, and does not remove Docker Hub from the build; changing the `FROM` lines to the mirror
>   outright — a developer or an air-gap build without access to ghcr could not build; one base image of our own with
>   the toolchains inside — quvi's Dockerfiles install nothing from a package source, so there is nothing to move.
> 영향 도메인: (build infrastructure, no spec)

## 1. Context

- 2026-11-23 the app image of q-play stopped building for hours because a package source it fetched from, a PPA, answered
  503; q-play moved what it fetches into a base image renewed weekly (q-play ADR x1xae2). The question was whether quvi
  needed the same.
- quvi's Dockerfiles install nothing from apt or a PPA. What they take from outside the repository is the three Docker
  Hub base images (by moving tag), Maven Central (already read through the runner's cache when it answers — control-plane
  `adr/b7lsfz`) and the npm registry (`web_quvi`'s `npm ci`). The build cache lives in the registry (`*-buildcache`), so a
  cache miss is not routine as it was at q-play.
- That leaves Docker Hub: every cold pull of a base image goes to it, anonymously, and it rate-limits and has outages.

## 2. Decision

1. `.github/base-images.txt` lists the Docker Hub images the Dockerfiles use. `mirror-base-images.yml` copies each to
   `ghcr.io/daquv-core/mirror/<name>:<tag>` (linux/amd64, the runners; labelled with this repository as the source so that
   its token can push the package again), every Monday 03:30 KST, on a change to the list, and on demand.
2. Both Dockerfiles take `ARG BASE_REGISTRY=docker.io/library` and build `FROM ${BASE_REGISTRY}/<name>:<tag>`.
3. The action `.github/actions/base-mirror`, run after the ghcr login in every job that builds an image, sets
   `BASE_REGISTRY_ARG` to the mirror when it holds every image of the list, and to nothing otherwise; the build commands
   pass it as they pass `MAVEN_MIRROR_ARG`.
4. A failed copy leaves the mirror as it was; a missing image sends the builds back to Docker Hub.

## 3. Consequences

- The tags still move with their upstream, as before, but at the week's pace and not at the pace of a cold pull — a
  commit's base image can be up to a week older than Docker Hub's.
- The mirror's first population is the first run of the mirror workflow (it runs when this change reaches main); until
  then every build takes Docker Hub.
- The npm registry is still reached directly. A runner-side npm cache, as Maven has, is control-plane's to give.
- A Dockerfile that adds a new base image adds its line to `.github/base-images.txt` too; otherwise that image keeps coming
  from Docker Hub while the others come from the mirror.
