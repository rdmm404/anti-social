import { h, keepKeys } from "./dom";
import { searchTarget, type Page } from "./routes";

/**
 * Our bar across the top of every page, in place of YouTube's: the way to the library, history
 * and settings, the search box, and what's left of the budget (budget.ts fills #as-meter).
 */

declare const SERVER: string;

const ID = "as-bar";

/** Draws the bar and marks where we are. Safe to call again and again. */
export function bar(page: Page): void {
  if (!document.body) return;
  let el = document.getElementById(ID);
  if (!el) {
    el = build();
    document.body.append(el);
  }
  const here = page !== "home" ? "" : location.hash === "#history" ? "history" : "library";
  for (const link of el.querySelectorAll<HTMLAnchorElement>("nav a")) {
    if (link.dataset.view === here) link.setAttribute("aria-current", "page");
    else link.removeAttribute("aria-current");
  }
  // On a results page the box holds what was searched for, unless it's being typed in.
  const input = el.querySelector("input")!;
  const query = page === "search" ? (new URL(location.href).searchParams.get("search_query") ?? "") : "";
  if (el.dataset.query !== query) {
    el.dataset.query = query;
    if (document.activeElement !== input) input.value = query;
  }
}

function build(): HTMLElement {
  const input = h("input", { type: "search", name: "q", placeholder: "Search, or paste a YouTube link", autocomplete: "off" });
  input.setAttribute("aria-label", "Search YouTube");
  const form = h("form", { role: "search" }, input, h("button", { type: "submit" }, "Search"));
  form.addEventListener("submit", (event) => {
    event.preventDefault();
    const target = searchTarget(input.value);
    if (target) location.assign(target);
  });
  const link = (view: string, href: string, label: string) => {
    const a = h("a", { href }, label);
    a.dataset.view = view;
    return a;
  };
  const el = h(
    "header",
    { id: ID },
    h("a", { class: "as-brand", href: "/" }, h("span", { class: "as-mark" }), "anti-social"),
    h("nav", {}, link("library", "/", "Library"), link("history", "/#history", "History"), h("a", { href: SERVER, target: "_blank", rel: "noopener" }, "Settings")),
    form,
    h("span", { id: "as-meter" }),
  );
  keepKeys(el);
  return el;
}
