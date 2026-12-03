import { CommonModule } from '@angular/common';
import { HttpClient } from '@angular/common/http';
import {
  AfterViewInit,
  Component,
  ElementRef,
  inject,
  OnDestroy,
  signal,
  ViewChild,
} from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { compile, EvalFunction } from 'mathjs';
import * as THREE from 'three';
import { OrbitControls } from 'three/examples/jsm/controls/OrbitControls.js';

export type CodeLanguage = 'python' | 'rust' | 'c' | 'java' | 'go';
export type PlotMode = '3d' | 'param3d' | '2d' | 'param2d' | 'polar';

export interface ExecuteCodeResultDto {
  stdout: string;
  stderr: string;
  exitCode: number;
  executionTimeMs: number;
  timedOut: boolean;
}

const MATH_SCOPE: Record<string, unknown> = {
  ln: (x: number) => Math.log(x),
  lg: (x: number) => Math.log10(x),
  sec: (x: number) => 1 / Math.cos(x),
  csc: (x: number) => 1 / Math.sin(x),
  cot: (x: number) => 1 / Math.tan(x),
  sech: (x: number) => 1 / Math.cosh(x),
  csch: (x: number) => 1 / Math.sinh(x),
  coth: (x: number) => 1 / Math.tanh(x),
  arcsin: (x: number) => Math.asin(x),
  arccos: (x: number) => Math.acos(x),
  arctan: (x: number) => Math.atan(x),
  arcsec: (x: number) => Math.acos(1 / x),
  arccsc: (x: number) => Math.asin(1 / x),
  arccot: (x: number) => Math.PI / 2 - Math.atan(x),
  sinc: (x: number) => (Math.abs(x) < 1e-8 ? 1 : Math.sin(x) / x),
  step: (x: number) => (x >= 0 ? 1 : 0),
  heaviside: (x: number) => (x >= 0 ? 1 : 0),
};

const STARTER_TEMPLATES: Record<CodeLanguage, { label: string; filename: string; code: string; stdin: string }> = {
  python: {
    label: 'Python 3',
    filename: 'main.py',
    stdin: '10',
    code: `import math, sys

n = int(sys.stdin.read().strip() or "10")
print(f"First {n} Fibonacci numbers & Golden Ratio convergence:")
a, b = 0, 1
for i in range(1, n + 1):
    ratio = b / a if a > 0 else 0.0
    print(f"F({i:2d}) = {b:6d} | ratio = {ratio:.6f}")
    a, b = b, a + b
print(f"Exact phi = {(1 + math.sqrt(5)) / 2:.6f}")`,
  },
  rust: {
    label: 'Rust',
    filename: 'main.rs',
    stdin: '',
    code: `fn main() {
    let n = 1000;
    let a = 0.0_f64;
    let b = std::f64::consts::PI;
    let h = (b - a) / (n as f64);

    let mut sum = a.sin() + b.sin();
    for i in 1..n {
        let x = a + (i as f64) * h;
        sum += if i % 2 == 0 { 2.0 * x.sin() } else { 4.0 * x.sin() };
    }
    let integral = sum * h / 3.0;
    println!("Integral of sin(x) over [0, pi] = {:.10}", integral);
}`,
  },
  c: {
    label: 'C (GCC)',
    filename: 'main.c',
    stdin: '',
    code: `#include <stdio.h>
#include <math.h>

int main(void) {
    printf("   x (rad) |    sin(x) |    cos(x)\\n");
    printf("-----------+-----------+-----------\\n");
    for (int i = 0; i <= 8; i++) {
        double x = i * M_PI / 4.0;
        printf("%10.4f | %9.5f | %9.5f\\n", x, sin(x), cos(x));
    }
    return 0;
}`,
  },
  java: {
    label: 'Java 21',
    filename: 'Main.java',
    stdin: '',
    code: `import java.util.stream.IntStream;

public class Main {
    public static void main(String[] args) {
        System.out.println("Prime numbers up to 50:");
        var primes = IntStream.rangeClosed(2, 50)
                .filter(Main::isPrime)
                .boxed()
                .toList();
        System.out.println(primes);
    }

    private static boolean isPrime(int n) {
        for (int i = 2; i * i <= n; i++) {
            if (n % i == 0) return false;
        }
        return true;
    }
}`,
  },
  go: {
    label: 'Go',
    filename: 'main.go',
    stdin: '',
    code: `package main

import (
	"fmt"
	"math"
)

func main() {
	terms := 100_000
	sum := 0.0
	for k := 0; k < terms; k++ {
		sign := 1.0
		if k%2 == 1 {
			sign = -1.0
		}
		sum += sign / float64(2*k+1)
	}
	approx := 4 * sum
	fmt.Printf("Leibniz Pi (%d terms): %.8f (error: %.2e)\\n", terms, approx, math.Abs(math.Pi-approx))
}`,
  },
};

@Component({
  imports: [CommonModule, FormsModule, RouterLink],
  selector: 'binaq-stem-playground-component',
  styleUrl: './stem-playground-component.css',
  templateUrl: './stem-playground-component.html',
})
export class StemPlaygroundComponent implements AfterViewInit, OnDestroy {
  private readonly http = inject(HttpClient);

  @ViewChild('canvas2d') canvas2dRef?: ElementRef<HTMLCanvasElement>;
  @ViewChild('container3d') container3dRef?: ElementRef<HTMLDivElement>;

  readonly activeWorkspace = signal<'plotter' | 'code'>('plotter');
  readonly plotMode = signal<PlotMode>('3d');

  // 1. 3D Explicit z = f(x, y)
  expr3d = 'sin(sqrt(x^2 + y^2)) * 2';
  wireframe3d = false;

  // 2. 3D Parametric (u, v in [0, 2*pi])
  param3dX = '5 * sin(u) * cos(v)';
  param3dY = '5 * sin(u) * sin(v)';
  param3dZ = '5 * cos(u)';

  // 3. 2D Explicit y = f(x)
  expr2d = 'sin(x) * cos(x / 2) + 0.2 * x';

  // 4. 2D Parametric (t in [0, param2dMaxT])
  param2dX = '5 * cos(t)';
  param2dY = '5 * sin(t)';
  param2dMaxT = 6.2832;

  // 5. 2D Polar r = f(theta) (theta in [0, polarMaxTheta])
  exprPolar = '5 * cos(4 * theta)';
  polarMaxTheta = 6.2832;

  domainRange = 8;
  readonly plotError = signal('');

  readonly presets3d = [
    { label: 'Ripple Wave', expr: 'sin(sqrt(x^2 + y^2)) * 2' },
    { label: 'Hyperbolic Saddle', expr: '(x^2 - y^2) / 10' },
    { label: 'Egg Carton', expr: 'cos(x) + sin(y)' },
    { label: 'Gaussian Peak', expr: '5 * exp(-(x^2 + y^2) / 14)' },
  ];

  readonly presetsParam3d = [
    { label: 'Sphere (R=5)', x: '5 * sin(u) * cos(v)', y: '5 * sin(u) * sin(v)', z: '5 * cos(u)' },
    {
      label: 'Torus (Donut)',
      x: '(5 + 2 * cos(v)) * cos(u)',
      y: '(5 + 2 * cos(v)) * sin(u)',
      z: '2 * sin(v)',
    },
    { label: 'Ellipsoid', x: '7 * sin(u) * cos(v)', y: '4 * sin(u) * sin(v)', z: '3 * cos(u)' },
    {
      label: 'Mobius Strip',
      x: '(4 + (v / 3.1416 - 1) * cos(u / 2)) * cos(u)',
      y: '(4 + (v / 3.1416 - 1) * cos(u / 2)) * sin(u)',
      z: '(v / 3.1416 - 1) * sin(u / 2)',
    },
  ];

  readonly presets2d = [
    { label: 'Damped Wave', expr: 'exp(-0.15 * abs(x)) * cos(3 * x)' },
    { label: 'Natural Log', expr: 'ln(x)' },
    { label: 'Cubic Polynomial', expr: '0.15 * (x^3 - 9 * x)' },
    { label: 'Sinc Function', expr: 'sinc(2 * x) * 5' },
  ];

  readonly presetsParam2d = [
    { label: 'Circle (R=5)', x: '5 * cos(t)', y: '5 * sin(t)', maxT: 6.2832 },
    { label: 'Ellipse', x: '7 * cos(t)', y: '4 * sin(t)', maxT: 6.2832 },
    { label: 'Lissajous Knot', x: '6 * sin(3 * t)', y: '6 * sin(2 * t)', maxT: 6.2832 },
    { label: 'Spiral', x: '0.35 * t * cos(t)', y: '0.35 * t * sin(t)', maxT: 18.85 },
  ];

  readonly presetsPolar = [
    { label: '8-Petal Rose', expr: '6 * cos(4 * theta)', maxTheta: 6.2832 },
    { label: 'Cardioid (Heart)', expr: '3.5 * (1 - sin(theta))', maxTheta: 6.2832 },
    { label: 'Limaçon', expr: '3 + 4 * cos(theta)', maxTheta: 6.2832 },
    {
      label: 'Butterfly Curve',
      expr: '1.8 * (exp(sin(theta)) - 2 * cos(4 * theta))',
      maxTheta: 12.5664,
    },
  ];

  private scene?: THREE.Scene;
  private camera?: THREE.PerspectiveCamera;
  private renderer?: THREE.WebGLRenderer;
  private controls?: OrbitControls;
  private surfaceMesh?: THREE.Mesh;
  private animFrameId?: number;

  readonly languages: { id: CodeLanguage; label: string }[] = [
    { id: 'python', label: 'Python' },
    { id: 'rust', label: 'Rust' },
    { id: 'c', label: 'C' },
    { id: 'java', label: 'Java' },
    { id: 'go', label: 'Go' },
  ];

  selectedLanguage: CodeLanguage = 'python';
  sourceCode = STARTER_TEMPLATES.python.code;
  stdinInput = STARTER_TEMPLATES.python.stdin;
  readonly runningCode = signal(false);
  readonly execResult = signal<ExecuteCodeResultDto | null>(null);

  ngAfterViewInit(): void {
    setTimeout(() => this.renderPlot(), 0);
  }

  ngOnDestroy(): void {
    this.dispose3D();
  }

  switchWorkspace(tab: 'plotter' | 'code'): void {
    this.activeWorkspace.set(tab);
    if (tab === 'plotter') {
      setTimeout(() => this.renderPlot(), 0);
    }
  }

  switchPlotMode(mode: PlotMode): void {
    this.plotMode.set(mode);
    this.plotError.set('');
    setTimeout(() => this.renderPlot(), 0);
  }

  applyPreset3d(expr: string): void {
    this.expr3d = expr;
    this.renderPlot();
  }

  applyPresetParam3d(p: { x: string; y: string; z: string }): void {
    this.param3dX = p.x;
    this.param3dY = p.y;
    this.param3dZ = p.z;
    this.renderPlot();
  }

  applyPreset2d(expr: string): void {
    this.expr2d = expr;
    this.renderPlot();
  }

  applyPresetParam2d(p: { x: string; y: string; maxT: number }): void {
    this.param2dX = p.x;
    this.param2dY = p.y;
    this.param2dMaxT = p.maxT;
    this.renderPlot();
  }

  applyPresetPolar(p: { expr: string; maxTheta: number }): void {
    this.exprPolar = p.expr;
    this.polarMaxTheta = p.maxTheta;
    this.renderPlot();
  }

  insertToken(token: string): void {
    const mode = this.plotMode();
    if (mode === '3d') {
      this.expr3d = this.expr3d ? `${this.expr3d} + ${token}` : token;
    } else if (mode === '2d') {
      this.expr2d = this.expr2d ? `${this.expr2d} + ${token}` : token;
    } else if (mode === 'polar') {
      const polarToken = token.replace(/\(x\)/g, '(theta)');
      this.exprPolar = this.exprPolar ? `${this.exprPolar} + ${polarToken}` : polarToken;
    }
    this.renderPlot();
  }

  renderPlot(): void {
    this.plotError.set('');
    const mode = this.plotMode();
    if (mode === '2d' || mode === 'param2d' || mode === 'polar') {
      this.dispose3D();
      this.draw2DPlot(mode);
    } else {
      this.draw3DPlot(mode === 'param3d');
    }
  }

  private draw2DPlot(mode: '2d' | 'param2d' | 'polar'): void {
    const canvas = this.canvas2dRef?.nativeElement;
    if (!canvas) return;
    const ctx = canvas.getContext('2d');
    if (!ctx) return;

    const w = canvas.width;
    const h = canvas.height;
    const r = this.domainRange;

    // Preserve 1:1 aspect ratio so circles and polar roses are never stretched into ovals
    const scale = Math.min(w, h) / (2 * r);
    const cx = w / 2;
    const cy = h / 2;
    const toPxX = (x: number) => cx + x * scale;
    const toPxY = (y: number) => cy - y * scale;

    ctx.clearRect(0, 0, w, h);
    ctx.fillStyle = '#0f172a';
    ctx.fillRect(0, 0, w, h);

    // Gridlines (Cartesian or Polar concentric rings)
    ctx.strokeStyle = '#1e293b';
    ctx.lineWidth = 1;
    const step = r <= 6 ? 1 : 2;

    if (mode === 'polar') {
      for (let rad = step; rad <= r * 1.5; rad += step) {
        ctx.beginPath();
        ctx.arc(cx, cy, rad * scale, 0, Math.PI * 2);
        ctx.stroke();
      }
      for (let deg = 0; deg < 180; deg += 30) {
        const a = (deg * Math.PI) / 180;
        ctx.beginPath();
        ctx.moveTo(cx - Math.cos(a) * w, cy - Math.sin(a) * w);
        ctx.lineTo(cx + Math.cos(a) * w, cy + Math.sin(a) * w);
        ctx.stroke();
      }
    } else {
      const maxUnitsX = Math.ceil(w / (2 * scale));
      const maxUnitsY = Math.ceil(h / (2 * scale));
      for (let gx = -maxUnitsX; gx <= maxUnitsX; gx += step) {
        ctx.beginPath();
        ctx.moveTo(toPxX(gx), 0);
        ctx.lineTo(toPxX(gx), h);
        ctx.stroke();
      }
      for (let gy = -maxUnitsY; gy <= maxUnitsY; gy += step) {
        ctx.beginPath();
        ctx.moveTo(0, toPxY(gy));
        ctx.lineTo(w, toPxY(gy));
        ctx.stroke();
      }
    }

    // Principal Axes
    ctx.strokeStyle = '#475569';
    ctx.lineWidth = 2;
    ctx.beginPath();
    ctx.moveTo(0, cy);
    ctx.lineTo(w, cy);
    ctx.moveTo(cx, 0);
    ctx.lineTo(cx, h);
    ctx.stroke();

    ctx.strokeStyle = '#38bdf8';
    ctx.lineWidth = 3;
    ctx.beginPath();

    try {
      if (mode === '2d') {
        const fn = compile(this.expr2d);
        fn.evaluate({ ...MATH_SCOPE, x: 1 });

        let started = false;
        const samples = 800;
        const xSpan = w / (2 * scale);
        for (let i = 0; i <= samples; i++) {
          const x = -xSpan + (i / samples) * (2 * xSpan);
          const y = Number(fn.evaluate({ ...MATH_SCOPE, x }));
          if (!Number.isFinite(y) || Math.abs(y) > r * 4) {
            started = false;
            continue;
          }
          const px = toPxX(x);
          const py = toPxY(y);
          if (!started) {
            ctx.moveTo(px, py);
            started = true;
          } else {
            ctx.lineTo(px, py);
          }
        }
      } else if (mode === 'param2d') {
        const fnX = compile(this.param2dX);
        const fnY = compile(this.param2dY);
        fnX.evaluate({ ...MATH_SCOPE, t: 0 });
        fnY.evaluate({ ...MATH_SCOPE, t: 0 });

        let started = false;
        const samples = 900;
        for (let i = 0; i <= samples; i++) {
          const t = (i / samples) * this.param2dMaxT;
          const x = Number(fnX.evaluate({ ...MATH_SCOPE, t }));
          const y = Number(fnY.evaluate({ ...MATH_SCOPE, t }));
          if (!Number.isFinite(x) || !Number.isFinite(y)) {
            started = false;
            continue;
          }
          const px = toPxX(x);
          const py = toPxY(y);
          if (!started) {
            ctx.moveTo(px, py);
            started = true;
          } else {
            ctx.lineTo(px, py);
          }
        }
      } else {
        const fnR = compile(this.exprPolar);
        fnR.evaluate({ ...MATH_SCOPE, theta: 0 });

        let started = false;
        const samples = 1000;
        for (let i = 0; i <= samples; i++) {
          const theta = (i / samples) * this.polarMaxTheta;
          const rad = Number(fnR.evaluate({ ...MATH_SCOPE, theta }));
          if (!Number.isFinite(rad) || Math.abs(rad) > r * 4) {
            started = false;
            continue;
          }
          const x = rad * Math.cos(theta);
          const y = rad * Math.sin(theta);
          const px = toPxX(x);
          const py = toPxY(y);
          if (!started) {
            ctx.moveTo(px, py);
            started = true;
          } else {
            ctx.lineTo(px, py);
          }
        }
      }
      ctx.stroke();
    } catch (e: unknown) {
      this.plotError.set(e instanceof Error ? e.message : 'Invalid equation syntax');
    }
  }

  private draw3DPlot(isParametric: boolean): void {
    const container = this.container3dRef?.nativeElement;
    if (!container) return;

    let fnExplicit: EvalFunction | undefined;
    let fnParamX: EvalFunction | undefined;
    let fnParamY: EvalFunction | undefined;
    let fnParamZ: EvalFunction | undefined;

    try {
      if (isParametric) {
        fnParamX = compile(this.param3dX);
        fnParamY = compile(this.param3dY);
        fnParamZ = compile(this.param3dZ);
        fnParamX.evaluate({ ...MATH_SCOPE, u: 1, v: 1 });
        fnParamY.evaluate({ ...MATH_SCOPE, u: 1, v: 1 });
        fnParamZ.evaluate({ ...MATH_SCOPE, u: 1, v: 1 });
      } else {
        fnExplicit = compile(this.expr3d);
        fnExplicit.evaluate({ ...MATH_SCOPE, x: 1, y: 1 });
      }
    } catch (e: unknown) {
      this.plotError.set(e instanceof Error ? e.message : 'Invalid 3D formula');
      return;
    }

    if (!this.renderer || !this.scene || !this.camera) {
      const width = container.clientWidth || 800;
      const height = 640;

      this.scene = new THREE.Scene();
      this.scene.background = new THREE.Color(0x0f172a);

      this.camera = new THREE.PerspectiveCamera(45, width / height, 0.1, 1000);
      this.camera.position.set(14, 12, 14);

      this.renderer = new THREE.WebGLRenderer({ antialias: true });
      this.renderer.setSize(width, height);
      this.renderer.setPixelRatio(Math.min(window.devicePixelRatio, 2));
      container.innerHTML = '';
      container.appendChild(this.renderer.domElement);

      this.controls = new OrbitControls(this.camera, this.renderer.domElement);
      this.controls.enableDamping = true;

      const grid = new THREE.GridHelper(20, 20, 0x334155, 0x1e293b);
      this.scene.add(grid);

      const axes = new THREE.AxesHelper(10);
      this.scene.add(axes);

      const ambient = new THREE.AmbientLight(0xffffff, 0.75);
      const dirLight = new THREE.DirectionalLight(0xffffff, 0.9);
      dirLight.position.set(10, 20, 10);
      this.scene.add(ambient, dirLight);

      const animate = () => {
        this.animFrameId = requestAnimationFrame(animate);
        this.controls?.update();
        if (this.renderer && this.scene && this.camera) {
          this.renderer.render(this.scene, this.camera);
        }
      };
      animate();
    }

    if (this.surfaceMesh) {
      this.scene.remove(this.surfaceMesh);
      this.surfaceMesh.geometry.dispose();
      (this.surfaceMesh.material as THREE.Material).dispose();
    }

    const segs = 72;
    const r = this.domainRange;
    const geom = new THREE.PlaneGeometry(2 * r, 2 * r, segs, segs);
    if (!isParametric) {
      geom.rotateX(-Math.PI / 2);
    }

    const pos = geom.attributes['position'];
    const colors: number[] = [];
    let minElevation = Infinity;
    let maxElevation = -Infinity;
    const elevations: number[] = [];

    if (isParametric && fnParamX && fnParamY && fnParamZ) {
      for (let i = 0; i < pos.count; i++) {
        const col = i % (segs + 1);
        const row = Math.floor(i / (segs + 1));
        const u = (col / segs) * Math.PI * 2;
        const v = (row / segs) * Math.PI * 2;

        let xVal = Number(fnParamX.evaluate({ ...MATH_SCOPE, u, v }));
        let yVal = Number(fnParamY.evaluate({ ...MATH_SCOPE, u, v }));
        let zVal = Number(fnParamZ.evaluate({ ...MATH_SCOPE, u, v }));
        if (!Number.isFinite(xVal)) xVal = 0;
        if (!Number.isFinite(yVal)) yVal = 0;
        if (!Number.isFinite(zVal)) zVal = 0;

        pos.setXYZ(i, xVal, zVal, -yVal);
        elevations.push(zVal);
        if (zVal < minElevation) minElevation = zVal;
        if (zVal > maxElevation) maxElevation = zVal;
      }
    } else if (fnExplicit) {
      for (let i = 0; i < pos.count; i++) {
        const x = pos.getX(i);
        const zCoord = pos.getZ(i);
        let heightVal = Number(fnExplicit.evaluate({ ...MATH_SCOPE, x, y: -zCoord }));
        if (!Number.isFinite(heightVal)) heightVal = 0;
        heightVal = Math.max(-r * 2, Math.min(r * 2, heightVal));
        pos.setY(i, heightVal);
        elevations.push(heightVal);
        if (heightVal < minElevation) minElevation = heightVal;
        if (heightVal > maxElevation) maxElevation = heightVal;
      }
    }

    const span = maxElevation - minElevation || 1;
    const color = new THREE.Color();
    for (const val of elevations) {
      const t = (val - minElevation) / span;
      color.setHSL(0.65 - t * 0.55, 0.85, 0.55);
      colors.push(color.r, color.g, color.b);
    }

    geom.setAttribute('color', new THREE.Float32BufferAttribute(colors, 3));
    geom.computeVertexNormals();

    const mat = new THREE.MeshStandardMaterial({
      vertexColors: true,
      side: THREE.DoubleSide,
      wireframe: this.wireframe3d,
      roughness: 0.35,
      metalness: 0.1,
    });

    this.surfaceMesh = new THREE.Mesh(geom, mat);
    this.scene.add(this.surfaceMesh);
  }

  private dispose3D(): void {
    if (this.animFrameId) {
      cancelAnimationFrame(this.animFrameId);
      this.animFrameId = undefined;
    }
    this.controls?.dispose();
    this.renderer?.dispose();
    this.renderer = undefined;
    this.scene = undefined;
    this.camera = undefined;
    this.surfaceMesh = undefined;
  }

  selectLanguage(lang: CodeLanguage): void {
    this.selectedLanguage = lang;
    this.sourceCode = STARTER_TEMPLATES[lang].code;
    this.stdinInput = STARTER_TEMPLATES[lang].stdin;
    this.execResult.set(null);
  }

  runCode(): void {
    if (!this.sourceCode.trim() || this.runningCode()) return;
    this.runningCode.set(true);

    this.http
      .post<ExecuteCodeResultDto>('/api/v1/playground/execute', {
        language: this.selectedLanguage,
        sourceCode: this.sourceCode,
        stdin: this.stdinInput,
      })
      .subscribe({
        next: (res) => {
          this.execResult.set(res);
          this.runningCode.set(false);
        },
        error: (err) => {
          this.execResult.set({
            stdout: '',
            stderr: err?.error?.message || 'Execution request failed. Make sure you are signed in.',
            exitCode: 1,
            executionTimeMs: 0,
            timedOut: false,
          });
          this.runningCode.set(false);
        },
      });
  }
}


