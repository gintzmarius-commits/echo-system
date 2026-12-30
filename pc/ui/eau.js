// La place prise sur un appareil : de l'eau dans une bulle de verre. Elle clapote quand on la touche, quand on y lâche un fichier, et quand son niveau change.
import { $ } from "./base.js";
const reduit = matchMedia("(prefers-reduced-motion: reduce)");

export class Eau {
  constructor(toile) {
    Object.assign(this, { toile, x: toile.getContext("2d"), niveau: 0, vise: 0, elan: 0, angle: 0, tour: 0, remous: 0, t: Math.random() * 9, avant: 0, image: 0 });
    new ResizeObserver(() => this.reveiller()).observe(toile);
  }
  /** part : de 0 (vide) à 1 (plein). */
  remplir(part) { this.vise = part; this.remuer(.5); }
  remuer(force, sens = 0) { this.remous = Math.min(1, this.remous + force); this.tour += sens; this.reveiller(); }
  reveiller() { this.avant = performance.now(); this.image ||= requestAnimationFrame(() => this.dessiner()); }

  dessiner() {
    const n = performance.now(), s = Math.min(.04, (n - this.avant) / 1000);
    this.avant = n;
    this.elan += ((this.vise - this.niveau) * 30 - this.elan * 5.4) * s;
    this.niveau += this.elan * s;
    this.tour += (-this.angle * 60 - this.tour * 3) * s;
    this.angle += this.tour * s;
    this.remous += -this.remous * s * .9;
    this.t += s;
    if (reduit.matches) Object.assign(this, { niveau: this.vise, angle: 0, remous: 0, elan: 0 });
    const { toile, x } = this, d = toile.clientWidth, e = devicePixelRatio, r = d / 2;
    if (toile.width !== Math.round(d * e)) toile.width = toile.height = Math.round(d * e);
    x.setTransform(e, 0, 0, e, 0, 0);
    x.clearRect(0, 0, d, d);
    x.save();
    x.beginPath();
    x.arc(r, r, r - 1, 0, 7);
    x.clip();
    x.translate(r, r);
    x.rotate(this.angle);
    const nuit = matchMedia("(prefers-color-scheme: dark)").matches, y = r - 2 * r * Math.max(0, Math.min(1, this.niveau));
    if (this.niveau > .004) for (const [c, haut, bas, a] of [[0, "#ecb4ff", "#a566ff", .55], [1, "#b678ff", "#7438f6", nuit ? .75 : .62]]) {
      const g = x.createLinearGradient(0, y, 0, r);
      g.addColorStop(0, haut);
      g.addColorStop(1, bas);
      x.fillStyle = g;
      x.globalAlpha = a;
      x.beginPath();
      x.moveTo(-r * 1.5, r * 2);
      const creux = (1.6 + 7 * this.remous) * (c ? .8 : 1);
      for (let i = -r * 1.5; i <= r * 1.5; i += 3) x.lineTo(i, y + creux * Math.sin((i / r) * 2.4 + this.t * (c ? -1.6 : 2.1) + c * 2) + (c ? 1 : -1.5));
      x.lineTo(r * 1.5, r * 2);
      x.fill();
    }
    x.restore();
    const calme = this.remous < .03 && Math.abs(this.elan) < .002 && Math.abs(this.vise - this.niveau) < .002 && Math.abs(this.tour) < .02 && Math.abs(this.angle) < .004;
    this.image = calme || !toile.isConnected ? 0 : requestAnimationFrame(() => this.dessiner());
  }
}
