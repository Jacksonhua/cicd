/** @type {import('tailwindcss').Config} */
export default {
  content: ['./index.html', './src/**/*.{ts,tsx}'],
  theme: {
    extend: {
      colors: {
        paper: '#F2EFE6',
        'paper-2': '#E8E3D6',
        ink: '#15150F',
        'ink-2': '#3D3B31',
        'ink-3': '#6B6659',
        rule: '#CFC6B4',
        'rule-2': '#DCD5C4',
        signal: '#C2410C',
        ok: '#2C6350',
        bad: '#9E2B1F',
        warn: '#9A6A0B',
        term: '#13130F',
        'term-line': '#2A2A21',
        'term-ink': '#E6E1D3',
      },
      fontFamily: {
        display: ['"Bahnschrift SemiCondensed"', 'Bahnschrift', '"Microsoft YaHei UI"', 'sans-serif'],
        sans: ['Bahnschrift', '"Microsoft YaHei UI"', '"Microsoft YaHei"', 'sans-serif'],
        mono: ['"Cascadia Code"', '"JetBrains Mono"', 'Consolas', 'monospace'],
      },
    },
  },
  plugins: [],
}
