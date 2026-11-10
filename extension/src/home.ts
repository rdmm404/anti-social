import { searchTarget } from "./routes";

const ID = "as-home";
const TITLE = "anti-social";

/** The home page is a search box and nothing else. */
export function home(show: boolean): void {
  const existing = document.getElementById(ID);
  if (!show) {
    existing?.remove();
    return;
  }
  // YouTube leaves the last video's title on the tab when it changes page without loading.
  if (document.title !== TITLE) document.title = TITLE;
  if (existing || !document.body) return;

  const main = document.createElement("main");
  main.id = ID;
  main.innerHTML = `
    <form role="search">
      <h1>anti-social</h1>
      <div class="as-row">
        <input type="search" name="q" aria-label="Search YouTube" placeholder="Search, or paste a YouTube link" autocomplete="off" autofocus>
        <button type="submit">Search</button>
      </div>
    </form>`;
  const input = main.querySelector("input")!;
  main.querySelector("form")!.addEventListener("submit", (event) => {
    event.preventDefault();
    const target = searchTarget(input.value);
    if (target) location.assign(target);
  });
  // YouTube's keyboard shortcuts would otherwise take keys typed here.
  for (const type of ["keydown", "keyup", "keypress"]) main.addEventListener(type, (event) => event.stopPropagation());
  document.body.append(main);
  input.focus();
}
