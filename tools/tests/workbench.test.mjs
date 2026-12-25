import test from "node:test";
import assert from "node:assert/strict";
import * as C from "../../app/src/main/assets/workbench/core.mjs";
function fixture() {
  const s = C.freshState();
  s.profiles.push({
    id: "model-a",
    name: "A",
    base: "https://example.com/v1",
    context: 64000,
    efforts: ["low", "high"],
    effortMode: "reasoning_effort",
    effortMap: { low: "low", high: "high" },
  });
  Object.assign(s.settings, {
    daily: "model-a",
    main: "model-a",
    complex: "model-a",
  });
  return s;
}
test("independent sessions and project memories are never mixed", () => {
  const s = fixture(),
    first = C.currentSession(s);
  C.currentProject(s).memory = "ALPHA-PRIVATE";
  first.memory = "SESSION-A";
  first.messages.push({ role: "user", content: "整理项目" });
  const p = {
    id: C.id("project"),
    title: "B",
    memory: "BETA-PRIVATE",
    acceptance: "",
    system: "",
    tasks: [],
  };
  s.projects.push(p);
  const second = C.addSession(s, "B-session", p.id);
  second.memory = "SESSION-B";
  second.messages.push({ role: "user", content: "你好" });
  const request = JSON.stringify(C.contextMessages(s, s.profiles[0]).messages);
  assert.match(request, /BETA-PRIVATE/);
  assert.match(request, /SESSION-B/);
  assert.doesNotMatch(request, /ALPHA-PRIVATE|SESSION-A/);
  assert.equal(first.messages.length, 1);
});
test("system/user roles and global/project/session inheritance", () => {
  const s = fixture(),
    session = C.currentSession(s);
  s.settings.system = "GLOBAL";
  C.currentProject(s).system = "PROJECT";
  session.system = "SESSION";
  session.userPrompt = "USER";
  assert.equal(C.effectiveSystem(s), "GLOBAL");
  session.systemScope = "project";
  assert.equal(C.effectiveSystem(s), "PROJECT");
  session.systemScope = "session";
  const packet = C.contextMessages(s, s.profiles[0]);
  assert.deepEqual(packet.messages[0], { role: "system", content: "SESSION" });
  assert.ok(
    packet.messages.some(
      (m) => m.role === "user" && m.content.includes("USER"),
    ),
  );
});
test("agents enforce global limit, dependency and concurrency", () => {
  const s = fixture();
  for (let i = 0; i < 10; i++)
    C.addAgent(s, { profile: "model-a", task: "Task " + i });
  assert.throws(() => C.addAgent(s, { profile: "model-a" }), /10/);
  s.settings.concurrency = 99;
  assert.equal(C.readyAgents(s).length, 3);
  s.agents[0].status = "running";
  s.agents[1].depends = [s.agents[0].id];
  assert.equal(C.readyAgents(s).length, 2);
  assert.ok(!C.readyAgents(s).includes(s.agents[1]));
  C.recoverInterrupted(s);
  assert.equal(s.agents[0].status, "unknown");
  assert.ok(!C.readyAgents(s).includes(s.agents[1]));
});
test("routing adapts max without inventing provider parameter", () => {
  const s = fixture();
  const r = C.route(s, "complex");
  assert.equal(r.requested, "max");
  assert.equal(r.effort, "high");
  assert.deepEqual(C.profileBody(r.profile, r.effort), {
    reasoning_effort: "high",
  });
  assert.deepEqual(
    C.profileBody({ ...r.profile, effortMode: "none" }, "max"),
    {},
  );
});
test("skills load at most two relevant approved bodies", () => {
  const s = fixture();
  s.skills = Array.from({ length: 8 }, (_, i) => ({
    name: "android-" + i,
    description: "安卓 性能",
    body: "BODY" + i,
    enabled: true,
    draft: i === 0,
  }));
  const found = C.relevantSkills(s, "安卓性能排查");
  assert.equal(found.length, 2);
  assert.ok(found.every((x) => !x.draft));
  assert.deepEqual(C.relevantSkills(s, "unrelatedphrase"), []);
});
test("TXT chunking and retrieval keep project boundaries", () => {
  const s = fixture(),
    p = C.currentProject(s).id;
  const chunks = C.chunkText("填充".repeat(5000) + "独有关键词");
  assert.ok(chunks.length > 2);
  s.documents = [
    { project: p, name: "here.txt", chunks },
    {
      project: "other",
      name: "secret.txt",
      chunks: [{ index: 1, text: "独有关键词 SECRET" }],
    },
  ];
  const found = C.retrieve(s, "独有关键词", p);
  assert.equal(found[0].name, "here.txt");
  assert.ok(found.length <= 3);
  assert.throws(() => C.chunkText("hello", 10, 10));
});
test("compression budget and summary keep raw history", () => {
  const s = fixture(),
    session = C.currentSession(s);
  session.messages = [
    { role: "user", content: "old" },
    { role: "assistant", content: "old answer" },
    { role: "user", content: "new" },
  ];
  session.summary = "retained-summary";
  session.summaryThrough = 2;
  const p = C.contextMessages(s, s.profiles[0]);
  assert.equal(session.messages.length, 3);
  assert.doesNotMatch(JSON.stringify(p.messages), /old answer/);
  assert.match(JSON.stringify(p.messages), /retained-summary/);
  assert.throws(() => C.validateContextSettings({ ...s.settings, target: 90 }));
});
test("planning rejects cyclic, future and oversized dependency lists", () => {
  const tasks = C.parsePlan(
    JSON.stringify({
      tasks: [
        { title: "one", depends: [] },
        { title: "two", depends: [0] },
      ],
    }),
  );
  assert.equal(tasks[1].depends[0], tasks[0].id);
  assert.throws(() => C.parsePlan('{"tasks":[{"title":"bad","depends":[0]}]}'));
  assert.throws(() =>
    C.parsePlan(
      JSON.stringify({
        tasks: Array.from({ length: 11 }, () => ({ title: "x" })),
      }),
    ),
  );
});
test("endpoint validation and key exclusion", () => {
  const s = fixture();
  assert.equal(
    C.apiURL(s.profiles[0], "/models"),
    "https://example.com/v1/models",
  );
  for (const base of [
    "http://example.com",
    "https://user:pass@example.com",
    "https://example.com/?x=1",
  ])
    assert.throws(() => C.apiURL({ base }, "/models"));
  for (const path of ["//other.com", "/../secret"])
    assert.throws(() => C.apiURL(s.profiles[0], path));
  assert.doesNotMatch(JSON.stringify(s), /access_token|apiKey/);
});
test("skill import validates format and interrupted chat is not retried", () => {
  assert.equal(
    C.importSkillText(
      "SKILL.md",
      "---\nname: example-skill\ndescription: sample\n---\nSteps",
    )[0].name,
    "example-skill",
  );
  assert.throws(() =>
    C.importSkillText("x.json", '{"skills":[{"name":"../x","body":"bad"}]}'),
  );
  const s = fixture();
  C.currentSession(s).pending = true;
  C.recoverInterrupted(s);
  assert.equal(C.currentSession(s).pending, false);
  assert.match(C.currentSession(s).lastError, /未知/);
});
