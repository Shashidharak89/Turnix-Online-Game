const list = document.querySelector("#screens");
const theme = document.querySelector("#theme");
const area = document.querySelector("#area");
const compare = document.querySelector("#compare");

for (const group of new Set(window.turnixScreens.map(([, , group]) => group))) {
    area.add(new Option(group, group));
}

function capture(id, title, mode, stage) {
    const figure = document.createElement("figure");
    const caption = document.createElement("figcaption");
    caption.textContent = stage === "before" ? "Before" : "After";
    const pending = document.createElement("div");
    pending.className = "pending";
    pending.textContent = "Capture pending";
    figure.append(caption, pending);
    const image = new Image();
    image.alt = `${title}, ${mode} theme, ${stage} redesign`;
    image.hidden = true;
    image.addEventListener("load", () => {
        image.hidden = false;
        pending.remove();
    }, { once: true });
    image.addEventListener("error", () => image.remove(), { once: true });
    image.src = `screenshots/${stage}/${mode}/${id}.png`;
    figure.append(image);
    return figure;
}

function render() {
    const cards = window.turnixScreens
        .filter(([, , group]) => !area.value || area.value === group)
        .map(([id, title, , description]) => {
            const card = document.createElement("article");
            const heading = document.createElement("h2");
            heading.textContent = title;
            const detail = document.createElement("p");
            detail.textContent = description;
            const shots = document.createElement("div");
            shots.className = "shots";
            if (compare.checked) shots.append(capture(id, title, theme.value, "before"));
            shots.append(capture(id, title, theme.value, "after"));
            card.append(heading, detail, shots);
            return card;
        });
    list.replaceChildren(...cards);
}

document.querySelector("form").addEventListener("change", render);
render();
