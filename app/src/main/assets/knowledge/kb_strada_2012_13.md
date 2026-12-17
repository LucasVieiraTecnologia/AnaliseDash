# Fiat Strada Working 1.4 8V Flex · 2012/2013 — revisão 1

## Fabricante e fichas técnicas
- Fire 1.368 cm³, 4 cilindros, correia dentada, injeção multiponto e ignição eletrônica Magneti Marelli. Ficha Working CS/CE 2013: tanque de 58 L. Manual Família Fire para Strada 1.4: NGK BKR6E e lenta de referência de 850 ± 50 rpm; conferir aplicação na etiqueta do veículo. Ignição com cabos e bobina na configuração Fire documentada. Reservatório auxiliar de gasolina para partida a frio. Pressão nominal do trilho específica da versão não confirmada.
- PBE 2013 em km/L, cidade/estrada: Working cabine curta ou estendida sem A/C, etanol 7,4/8,4 e gasolina 10,8/12,2; cabine dupla com A/C, etanol 7,2/8,2 e gasolina 10,5/12,0. São referências de ensaio, não valores mínimos. Relatos não controlam carga, cabine, pneus nem percurso.

Como triagem do próprio veículo, queda repetida de cerca de 20% em relação a uma linha de base tanque-a-tanque pode motivar inspeção depois de igualar rota e combustível. É um critério de investigação, não limite Fiat. Sem linha de base e condições comparáveis, deixe o consumo inconclusivo.

## Interpretação das leituras
- ECT e ventilação: acompanhar aquecimento sob carga e em lenta, condições de trânsito e acionamento com A/C. Limites por estágio de ventoinha e tempo médio de aquecimento não confirmados. O patamar de triagem do app não descreve calibração Fiat.
- B1S1 estreita, quando confirmada: cerca de 0,1 V pobre a 0,9 V rica em malha fechada quente; corte de combustível altera leitura. Mínimo de oscilações por minuto não confirmado para UC específica; K-line pode perder cruzamentos.
- MAP: 25–50 kPa é triagem genérica em lenta quente estável, não especificação Fire 1.4. Compare também com barometria com motor parado. MAP alto com trims positivos em lenta em relação à carga é hipótese de ar falso; compare vedação, compressão, sincronismo e sinal do sensor.
- STFT/LTFT: ±10% é triagem genérica em malha fechada. Suspeite de desvio persistente e considere adaptação depois de trocar de combustível. Sem 0152 válido, não estimar porcentagem real de etanol. TPS em lenta não precisa zerar; controlar suavidade do sinal. Avanço não tem faixa fixa para toda carga. Tensão: ~12,6 V em repouso é referência genérica; 13–14,8 V é triagem da carga, com confirmação nos bornes.

## Comunicação
- IAW 4GF e outras variantes são hipóteses; 7GF não identifica essa versão sem etiqueta/calibração. O app consulta ATDPN; KWP e CAN não são exclusivos de um perfil. 0902, 0904 e 0152 podem faltar. Tratar as demais leituras a partir da máscara/resposta da ECU e manter 03 confirmado separado de 07 pendente.

## Sintomas e hipóteses para verificar
- Lenta irregular: comparar TPS, MAP e temperaturas; inspecionar TBI, admissão e vácuo. Falha/corte intermitente: verificar ignição, cabos, bobina, alimentação e sinal de rotação/fase conforme DTC. Superaquecimento: confirmar leitura e condição do sistema, sem abrir reservatório quente. Correções após mudar de combustível: comparar percurso de adaptação e verificar combustível/sonda/pressão com ferramenta apropriada. Relatos de elétrica e consumo não demonstram causa crônica.

Fontes: ficha Working CS/CE https://download.uol.com.br/carros/ficha_Strada_Working_14_CS_CE_2013.pdf ; Fiat Família Fire https://sitedofiatpalio.com.br/manual-palio-fire-2012.pdf ; PBE comparativo https://www.gov.br/inmetro/pt-br/assuntos/regulamentacao/avaliacao-da-conformidade/programa-brasileiro-de-etiquetagem/tabelas-de-eficiencia-energetica/veiculos-automotivos-pbe-veicular/veiculos-leves-2013 ; relatos https://www.opinautos.com.br/pt/fiat/strada/opinioes .
