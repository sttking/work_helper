package com.daquv.quviagent.contract;

import java.util.List;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Bodies of the market at {@code /api/market/**}: Apps and Skills anyone puts up, each kind in its own tab, reaching
 * only the people who pick them. Ids are decimal strings, times epoch milliseconds, revisions numbers from 1. A refusal is
 * the common error envelope with a {@code market.*} code (or {@code auth.*}); the screen picks the words.
 */
public final class MarketApi {

    private MarketApi() {
    }

    /**
     * {@code GET /api/market}. {@code adminOf}: the kinds ({@code APP}, {@code SKILL}) the caller may take down and set a
     * maintainer for. {@code skillsOpen}: whether the deployment's personal context setting lets people pick and put up a
     * Skill. {@code ownSkills}: the caller's own Skills, which put-up moves into the market.
     */
    @WireRecord
    public record Overview(List<Item> items, List<String> adminOf, Boolean skillsOpen, List<OwnSkill> ownSkills) {
    }

    @WireRecord
    public record OwnSkill(String id, String name) {
    }

    /**
     * One item that is up, at its latest revision. {@code mine} is the caller's pick, absent when they have none.
     * {@code offeredTo} is the account a handover is offered to, absent when none stands. {@code uses} lists every person
     * who used it, most recent first.
     */
    @WireRecord
    public record Item(String id, String kind, String name, String requirements, Person maintainer, Person offeredTo,
                       Revision latest, Integer picks, Integer openProposals, Pick mine, List<Use> uses,
                       Long createdAt) {
    }

    /** {@code left}: the account can no longer sign in. */
    @WireRecord
    public record Person(String id, String name, Boolean left) {
    }

    /**
     * One revision. An app's is its bundle ({@code bundleHash}) and the name and icon its manifest gives ({@code title},
     * {@code icon}); a Skill's is its application condition ({@code description}) and {@code body} — the body is left out of a list of
     * revisions, and so is {@code icon}. {@code proposal} is the number of the proposal it took, absent when the maintainer saved it.
     */
    @WireRecord
    public record Revision(Integer number, String savedBy, Long savedAt, String note, String bundleHash, String title,
                           String description, String body, Integer proposal, String icon) {
    }

    @WireRecord
    public record RevisionList(List<Revision> items) {
    }

    /**
     * The caller's pick. {@code alias}: the name it is carried under for them (an app's address word, a Skill's name).
     * {@code follows}: it carries the latest revision; otherwise it holds {@code carried}. {@code hidden}: something
     * else they see took the alias since, so it is not carried until they pick it again under another.
     */
    @WireRecord
    public record Pick(String alias, Boolean follows, Integer carried, Boolean hidden) {
    }

    @WireRecord
    public record Use(Person person, Long count, Long lastUsedAt) {
    }

    /**
     * {@code POST /api/market/apps}: {@code app} is the body an app is published with ({@code app-input}) without
     * {@code needs}; its {@code id} becomes the market name. Or {@code appId}, one of the caller's own apps as it is now: the
     * app stays theirs and the server makes the market name from its id. One of the two.
     */
    @WireRecord
    public record AppPutUp(JsonNode app, String appId, String requirements) {
    }

    /** {@code POST /api/market/skills}: one of the caller's own Skills by id, moved into the market. */
    @WireRecord
    public record SkillPutUp(String itemId, String requirements) {
    }

    /**
     * Pick ({@code alias} absent: the market name), move on ({@code revision} only) and revert ({@code revision} is the
     * one laid on top, {@code base} the latest the caller saw). {@code revision} on pick and move on is the one the caller
     * was shown; a newer one refuses.
     */
    @WireRecord
    public record PickInput(String alias, Integer revision, Integer base) {
    }

    @WireRecord
    public record FollowInput(Boolean on) {
    }

    /**
     * A maintainer's save and anyone's proposal: {@code base} is the revision the edit started from; {@code app} (an
     * {@code app-input} body without {@code needs}, whose {@code id} is the market name) or {@code description} and
     * {@code body} for a Skill.
     */
    @WireRecord
    public record ContentInput(Integer base, String note, JsonNode app, String description, String body) {
    }

    @WireRecord
    public record RequirementsInput(String requirements) {
    }

    /** Hand over and set a maintainer: an account id; absent on hand over takes the standing offer back. */
    @WireRecord
    public record PersonInput(String to) {
    }

    @WireRecord
    public record AnswerInput(Boolean accept) {
    }

    /** {@code state}: {@code OPEN}, {@code TAKEN}, {@code DECLINED} or {@code WITHDRAWN}. */
    @WireRecord
    public record Proposal(Integer number, Person author, Integer base, String note, String state, Long createdAt,
                           String decidedBy, Long decidedAt, Integer takenRevision, String bundleHash, String title,
                           String description, String body) {
    }

    @WireRecord
    public record ProposalList(List<Proposal> items) {
    }
}
