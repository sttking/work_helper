# qwttv0. The conversation sandbox takes its toolchain from a profile's image, and the standard image carries none — Decision Record

> Date: 2026-12-19
> Decision: A System Admin registers sandbox profiles (a name, an image reference, plain environment variables, some only where a package mirror is named). The person who made a conversation picks one by name; that conversation's container is made from its image. The standard image keeps the common tools and drops the JDK. Quring bakes no language toolchain and names no company.
> Rejected: baking Maven (and Go, uv) into the standard image — quring is delivered to customers, and one company's build tools would ship to all of them; a profile per repository — a conversation has no repository to key on; an install recipe run in the container — the container has a read-only root and no network, so a recipe would need a writable layer and egress that SBX-I3 and SBX-I14 close; deployment-wide env only — every conversation would get the same tools.
> Affects: `sandbox.md` SBX-I15

## 1. Context

The first answer to "JVM builds in the sandbox" was Maven in the standard image and a `central` mirror written for it. That was wrong for a product delivered to customers. The same need holds for Go, uv and whatever a customer builds with.

The request named a per-repository feature of another product to move over. Reading that product's code and decisions found none: it bakes one image for every conversation, reads version files from the cloned repository with a version manager inside that image, and sets one deployment-wide mirror. What it has is a single image and a single mirror setting, both in deployment environment, with no table, screen or tool. So there was nothing to port; this decision is new.

## 2. Decision

- A profile is a row: name, description, image reference, and environment variables of two scopes — always, and only where the deployment names a package mirror (with `{mirror}` and `{mirrorHost}` filled in). Values are plain text.
- The conversation's owner picks a profile by name, in a table of its own keyed by the conversation. No pick means the standard image.
- The container's recorded image and layout include the profile's image and a fingerprint of its variables, so a change replaces the container at the next call and keeps the volume, as an image change already does (SBX-I5).
- The one-shot container that writes files into the volume keeps using the standard image: it needs `sh`, `tar` and `find` and has nothing to do with the profile.
- The standard image drops the JDK. Node, Python and `build-essential` stay for now; moving them follows the same rule and is a separate step because deployments running without a profile depend on them today.
- Mirror settings for a tool are the profile's: the image carries the tool's settings file, and the profile's mirror variables point the tool at it. The agent's own go, npm and pip variables stay as they were.
- The screen and the conversation's settings tool go through one service; the pick is the conversation's own and has no tool.

## 3. Why

The deployer, not the product, knows which toolchains a customer builds with, and the deployer is already the one who builds and publishes images. A name-and-image registry gives each deployment its own environments without the product naming any tool. Keeping the pick on the conversation fits what a conversation is here: it owns a container, a volume and a workspace, whereas a repository is something the model clones with `gh` at run time.

## 4. Consequences

- **`sandbox.md`** — SBX-I15 holds the rules; SBX-I3 and SBX-I14 are unchanged, since a profile's container is closed the same way and reaches only the mirror and the relay.
- Selecting a repository could later choose a profile automatically; that needs the conversation to know its repository first.
- A profile's image must hold a shell, `tar`, `find` and `timeout`. A deployer builds it from the standard image or satisfies that itself.
- Variables are visible to the code in the sandbox, so no secret belongs in one.

## Appendix

### Changelog
- **2026-12-19** — Written.
