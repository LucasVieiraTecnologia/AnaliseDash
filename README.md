# Dado Inteligente Dash 0.9.0

App Android para o Fiat Palio Fire Economy 1.0 Flex 2010, voltado ao Vgate iCar Pro 2S, com telemetria OBD de leitura, simulador, perfis Fiat e diagnóstico por IA.

## Guia da 0.9.0

A nova identidade usa um D turquesa com ponteiro laranja. O nome técnico do pacote de teste continua igual para preservar a atualização, as preferências e o banco de viagens.

- **Viagens → Resumo de viagens** mostra o dia atual, os últimos sete dias ou os últimos 30 dias, incluindo hoje. A consulta usa o horário local de início da viagem e considera todos os trajetos gravados no período para o veículo selecionado. O gráfico mostra quilômetros por dia, incluindo os dias sem deslocamentos. O resumo não inclui capturas manuais.
- **Manutenção** mostra na aba Viagens os serviços cadastrados com até 500 km restantes e identifica os vencidos. Para uma estimativa útil, ajuste o odômetro e mantenha os registros de viagens atualizados.
- **Modo condução** exibe um relógio de 24 horas em telas largas com espaço suficiente. A calculadora de entrega e os quatro estilos de painel continuam disponíveis.
- **Atualização** instale o APK nos dois aparelhos para usar o espelho com a mesma versão. A versão distribuída é um APK de teste assinado e a chave privada não faz parte do código-fonte.

## Recursos da 0.8.0

### Esgoo e Galaxy

Use a mesma versão nos dois aparelhos. Cada aparelho mantém a escolha de mostrador. Em Painel, use GT para ver velocidade central, rotação em escala de 0 a 7 mil rpm, temperatura e tensão. Em larguras muito pequenas com texto ampliado, o app usa a disposição digital para acomodar os valores. O modo Eco mostra o consumo instantâneo no alto da tela de condução. Os avisos ficam fora da área de rolagem dos instrumentos.

### Espelho e identificação de falhas

1. Com o veículo parado, conecte o Vgate a um único aparelho. Se optar pelo Galaxy, confirme o perfil do Palio nele. Confira o preço em Viagens → Combustível e avisos.
2. Conecte a Esgoo ao ponto de acesso do Galaxy ou ligue ambos à mesma rede Wi-Fi privada. Alguns aparelhos não expõem a interface do ponto de acesso ou bloqueiam a conexão entre clientes. Nesse caso experimente outra rede local.
3. Em Scanner → Espelho Wi-Fi no Galaxy, escolha Compartilhar neste Galaxy. Na Esgoo, abra a mesma área, informe o IP e a chave e toque em Receber na central. A chave aceita espaços entre os grupos. A cada nova sessão de compartilhamento é gerada outra chave.
4. Abra Painel → Eco na central. A mesma sessão transmite os instrumentos, informações de saúde, consumo estimado, distância, cobertura do cálculo e preço do combustível. Ela não transfere o banco de viagens. Na aba Viagens, o histórico e a manutenção continuam locais. O compartilhamento de GPS é separado e opcional em Radares.
5. Abra Scanner → Histórico para ver as últimas 12 mudanças, com horários. O histórico fica na memória durante a sessão. Uma rede sem resposta, falha de autenticação e Galaxy sem OBD têm mensagens distintas. O emissor descarta instrumentos e dados Eco quando a amostra do computador de bordo tem mais de 2,5 segundos ou a sessão saiu de leitura ao vivo. Cada sensor mantém também seu próprio prazo de validade. Se o GPS fornecer velocidade, a fonte é indicada.

### Planejamento de rota

Em Viagens → Calcular viagem ou entrega informe distância, consumo em km/L e preço. O preço cadastrado é usado se o campo de substituição ficar vazio. Use a média da viagem atual quando disponível ou digite uma média adequada para o trecho. Inclua o retorno vazio, eventuais despesas, reserva por quilômetro, valor recebido e duração total com espera. O cálculo é local, não modifica o preço salvo e não grava uma viagem.

Exemplo de conferência com números fictícios. Para 40 km de entregas e 20 km de retorno, com 12 km/L e R$ 6,00 por litro, o gasto de combustível é R$ 30,00. Com reserva de R$ 0,20/km e R$ 8,00 extras, o custo soma R$ 50,00. Recebendo R$ 110,00 em 120 minutos, o saldo sobre os custos informados fica em R$ 60,00, R$ 1,00/km e R$ 30,00/h.

### Testes

A suíte inclui transporte criptografado entre sockets locais, chave incorreta, formato anterior, mensagens de radares, cálculo de rota, regras de expiração e histórico de estados. Isso não mede compatibilidade de rádio, uso de memória, FPS ou recorte visual na central física. O pacote é uma compilação de teste Android. O código-fonte não inclui credenciais de assinatura.

## Histórico da 0.7.0

- **Navegação**. A barra fica na lateral em telas horizontais com pelo menos 585 dp de largura e fonte padrão. No celular em pé, use a barra inferior. A aba Análise abre o diagnóstico. Voltar retorna ao painel.
- **Mostradores**. Em Painel, escolha Arco, Digital ou Eco. A escolha fica salva em cada aparelho e também é usada no modo condução. Na central, experimente Digital para priorizar a velocidade.
- **Custo por quilômetro**. Em Viagens → Combustível e avisos, informe o preço por litro e salve. O modo Eco usa o preço atual multiplicado pelos litros estimados, divididos pelos quilômetros em intervalos com as duas medições. O cálculo exige ao menos 100 m comparáveis, preço positivo e consumo disponível. O percurso total pode incluir trechos sem medição de consumo. A partir da 0.8.0, o consumo também pode ser exibido pelo espelho.
- **Gráficos**. Em Painel → Gráficos ao vivo, escolha Motor, RPM, Tensão ou Velocidade. Mínimo e máximo são calculados sobre as leituras disponíveis na janela de 60 s. O app registra o valor exibido uma vez por segundo enquanto está em primeiro plano, sem consultas extras ao scanner. O histórico é temporário e pode reiniciar ao girar a tela ou trocar de fonte. O traçado é interrompido se faltar uma leitura, se houver pausa longa ou se a velocidade mudar entre GPS e ECU.
- **Scanner**. Confira quantos dos quatro instrumentos recebem dados e a idade informada para cada sinal. O tempo indicado no espelho corresponde à idade na origem. O GPS alternativo aparece no velocímetro e não conta como leitura de velocidade da ECU.
- **Alertas**. Avisos de atenção e críticos continuam visíveis nas abas. O simulador permite verificar o comportamento sem conexão ao carro.

## Galaxy e central Android

O mesmo APK preview atende aos dois aparelhos. O painel usa a largura disponível em dp e a escala de texto. Em telas largas, a velocidade fica à esquerda. Em telas estreitas, os outros instrumentos ficam abaixo. No modo condução a altura se adapta à área disponível. A régua é uma referência visual de escala, sem indicar faixas de operação. Os alertas ficam acima dos instrumentos.

### Primeira conexão com o veículo estacionado

1. Abra Scanner, conceda a permissão solicitada e busque o Vgate iCar Pro 2S. Se necessário, toque em Ver todos. Para Bluetooth clássico, confira os adaptadores pareados nas opções de Bluetooth.
2. Confirme o perfil do veículo quando solicitado. Confira a indicação OBD conectado. Em Painel, abra Saúde, sensores e viagem para ver a cobertura, as fontes disponíveis e os parâmetros da ECU.
3. Caso a central não permita conectar ao adaptador, use o Galaxy com o Vgate. Com os dois na mesma rede Wi-Fi, abra Scanner → Espelho Wi-Fi no Galaxy e toque em Compartilhar neste Galaxy. Na Esgoo, abra a mesma seção e informe o IP e a chave exibidos. Mantenha apenas um aparelho conectado ao scanner.
4. Para compartilhar também o GPS, configure essa função separadamente na aba Radares. Quando o monitoramento fornece velocidade GPS e falta velocidade da ECU, o mostrador identifica a fonte GPS. Uma leitura válida de zero da ECU é preservada. Um traço indica valor indisponível.
5. Com o carro parado, abra Modo condução e confira a legibilidade. Teste a perda de sinal e o retorno da conexão. Se for testar alertas no simulador, desconecte a sessão real primeiro. Desative a simulação antes de usar os dados do veículo.

### Desempenho e validação

O painel principal recebe um resumo das medições. A lista de sensores e o catálogo de PIDs são abertos sob demanda. A busca BLE agrupa atualizações da lista a cada 400 ms e publica os resultados finais ao encerrar. A imagem do ícone passou de 1254 para 384 pixels de lado. A rotina de consulta OBD permanece a mesma.

Para reproduzir o build, use JDK 17, SDK Android 36 e execute `./gradlew -PparallelPackage=true :app:assembleDebug :app:testDebugUnitTest`. A assinatura de depuração local depende do computador. O projeto não inclui a chave de assinatura. Validação automatizada de lógica, sem ensaio de campo, medição de FPS ou de memória nos aparelhos.

## Usar o simulador

1. Abra o app e ligue **Modo simulador**. O motor simulado começa frio, permanece em marcha lenta e depois acelera e desacelera em um ciclo. A tela mostra os mesmos sinais do monitor OBD.
2. Ligue **Simular superaquecimento**. A temperatura sobe de 97 °C, o alerta de atenção aparece a partir de 100 °C e o crítico a partir de 105 °C. Desligue a chave para voltar à temperatura do ciclo.
3. Observe o consumo estimado a partir da telemetria simulada em L/h e km/L. O valor em km/L fica indisponível com o veículo simulado parado. A opção de modo simulador é lembrada entre aberturas.

## Versão 0.5.7

- **Modo condução:** velocidade ganha destaque, com rotação, arrefecimento e tensão ao lado na central e abaixo no celular. O cabeçalho indica a origem da telemetria. Leituras ausentes aparecem como **—**.
- **Scanner:** o painel oferece a próxima ação conforme o estado da conexão. A aba Scanner acompanha busca, Bluetooth, ECU e reconexão, com acesso às permissões quando necessário.
- **Diagnóstico:** os cartões mostram primeiro os códigos e as leituras disponíveis. Abra as seções do cartão para acessar os detalhes locais ou da análise por IA.

## Versão 0.5.6

- O Scanner entra em **Telemetria do veículo** assim que recebe a primeira leitura válida da ECU. A consulta do chassi e da calibração ocorre entre as leituras do painel. Se a ECU anunciar os dados que oferece, o app consulta apenas os itens disponíveis.
- Um timeout da identificação encerra o canal atual para descartar respostas atrasadas. Após a reconexão, a telemetria volta a partir das leituras da ECU. Se a identificação continuar indisponível, confirme o perfil do Fiat manualmente.
- Selecionar um adaptador Bluetooth Clássico usa diretamente o endereço SPP escolhido. Após uma perda de sinal, o app também pode voltar a negociar o protocolo automático se o KWP rápido usado antes ficar indisponível.

## Versão 0.5.5

- **Modo condução** mostra velocidade, rotação, temperatura e tensão no celular e na central. No espelho Wi-Fi, o painel usa as leituras do Galaxy e sinaliza a origem dos dados. Uma leitura ausente aparece como **—**. Atualize o Galaxy e a central para exibir a velocidade no espelho.
- **Scanner** encerra a sessão após dois minutos de RPM zero contínuo também em ECUs sem leitura de velocidade. Para modos 03 e 07 sem resposta válida, a próxima consulta automática aguarda cinco minutos. A coleta manual continua disponível na aba **Diagnóstico**.

## Conectar ao Vgate

1. Com o carro parado e a ignição ligada, conecte o Vgate à porta de diagnóstico e feche outros apps que estiverem usando o adaptador.
2. Na aba **Scanner**, toque em **Buscar scanner Bluetooth (BLE)** e autorize **Dispositivos próximos** quando o Android pedir. Toque no Vgate na lista para iniciar a conexão. Buscar o scanner encerra o modo simulador. Se a permissão foi bloqueada, abra **Mais opções de Bluetooth → Permissões do app**.
3. Para usar Bluetooth Clássico, pareie o Vgate nas configurações do Android e abra **Mais opções de Bluetooth → Listar scanners clássicos pareados**. Selecione a opção SPP do adaptador e toque em **Conectar scanner**.
4. Autorize a notificação se quiser ver o estado da conexão fora do app. Toque em **Conectar** e espere o estado **Telemetria do veículo**. As medidas sem leitura válida aparecem como **—**. A tensão em **ATRV** vem do adaptador, e a tensão em **0142** vem da ECU quando o PID é suportado.
5. No primeiro teste com o Palio parado, ligue o motor e confira se a rotação e a temperatura aparecem. Encerre pelo botão **Desconectar scanner** ou pela notificação. Desligue a ignição e retire o adaptador ao terminar o teste.

O app tenta BLE antes de SPP quando os dois caminhos estão disponíveis. A descoberta GATT procura as pontes seriais conhecidas 18F0, FFF0, FFE0 ou Nordic UART e verifica as propriedades de leitura por notificação e de escrita. A correspondência do perfil GATT com a revisão física do iCar Pro 2S e o suporte do firmware da ESSGOO a BLE/SPP precisam ser confirmados no equipamento. Se a central expõe o Bluetooth somente em um app próprio e não entrega BLE/RFCOMM aos apps Android, experimente o Galaxy conectado diretamente ao scanner. A descoberta lê os anúncios Bluetooth em primeiro plano. A reconexão reutiliza o endereço salvo. Se o periférico mudar de endereço, refaça a seleção.

## Sessão OBD

O app aceita apenas comandos OBD de leitura e comandos ELM específicos para configuração temporária e consulta do adaptador. A verificação ocorre antes de cada envio Bluetooth. A seleção temporária começa com `ATTP0` e pode tentar `ATTP5` para KWP rápido quando a busca inicial fica sem resposta. O adaptador recebe `ATM0` para desativar a gravação automática do protocolo. Em ISO/KWP ou quando o protocolo é desconhecido, o app solicita `ATSW00` para suspender as mensagens periódicas do adaptador.

A fila aguarda o prompt `>` e mantém um intervalo de 250 ms entre o fim de uma resposta e o próximo envio. Um timeout invalida a sessão serial. O monitor prioriza temperatura, rotação e velocidade e consulta os PIDs anunciados pela ECU. Se a ECU responder sem informar a lista de suporte, o monitor usa apenas os sinais básicos que responderem à sondagem. Códigos confirmados são lidos periodicamente. Códigos pendentes são também consultados em baixa frequência. O freeze frame é buscado ao solicitar um diagnóstico.

A conexão real pode continuar em segundo plano enquanto o serviço `connectedDevice` estiver ativo. Se o Android encerrar o processo, abra a aba **Scanner** e inicie outra conexão. Em perdas comuns de comunicação, o app espera 10, 20 e 40 segundos antes das três novas tentativas. O serviço encerra a sessão se receber erro de barramento, reinicialização por baixa tensão ou indicação de buffer cheio. Com leituras contínuas de RPM zero por dois minutos, a sessão encerra se a velocidade for zero ou se a ECU não disponibilizar o PID de velocidade. Quando o PID está disponível, perda de leitura ou movimento interrompe a contagem. O simulador funciona sem Bluetooth.

- Android 12 ou superior usa `BLUETOOTH_CONNECT` para conectar e `BLUETOOTH_SCAN` para buscar. Até Android 11, ative a localização do sistema e conceda a permissão de localização para a busca BLE.
- Android 13 ou superior pede `POST_NOTIFICATIONS` para mostrar a notificação na gaveta.
- Android 14 e 15 aplicam as regras de serviço `connectedDevice`. A primeira conexão parte do app visível.

[Permissões Bluetooth](https://developer.android.com/develop/connectivity/bluetooth/bt-permissions) · [Serviço connectedDevice](https://developer.android.com/develop/background-work/services/fgs/service-types) · [Recriação de serviços no Android](https://developer.android.com/reference/android/app/Service#START_NOT_STICKY) · [Referência ELM327](https://www.elmelectronics.com/wp-content/uploads/2017/04/ELM327L_DSB.pdf) · [Vgate iCar Pro 2S](https://vgatemall.com/products-detail/i-80)

## Abrir e verificar no Android Studio

Extraia o projeto, abra a pasta `PalioDashPro` e use JDK 17 com Android SDK Platform 36. O Gradle Wrapper usa a versão 8.13.

```sh
./gradlew :app:testDebugUnitTest :app:assembleDebug :app:lintDebug
```

No PowerShell, use `.\gradlew.bat` com as mesmas tarefas. O APK é gerado em `app/build/outputs/apk/debug/app-debug.apk`. O pacote padrão é `br.com.paliodash.pro`. O APK distribuído para atualizar o Dado Inteligente Dash 0.5.2 usa `-PparallelPackage=true`, pacote `br.com.paliodash.pro.preview`, `minSdk = 23` e `targetSdk = 35`.

| Pacote | Responsabilidade |
| --- | --- |
| `domain` | PIDs monitorados, valores com tempo de coleta, estado da sessão e contrato de telemetria |
| `data.bluetooth` | Descoberta, fila de notificações BLE, ponte serial e socket RFCOMM |
| `data.obd` | Fila ELM327, negociação de protocolo, parser hexadecimal, coleta dos PIDs e simulador |
| `service` | Ciclo de vida da conexão e notificação persistente |
| `presentation` | Activity Compose, configuração e ViewModel |
| `PalioDashApp` | Injeção manual, estado do app e preferências da Fase 3 |

## Computador de bordo, alertas e histórico

Ajuste combustível, percentual volumétrico de etanol para mistura, eficiência volumétrica e preço em **Combustível e avisos**. Speed-Density estima massa de ar com MAP, IAT, RPM e a cilindrada do perfil (999, 1.368 ou 1.332 cm³). Usa AFR 14,7 para o perfil gasolina e 9,0 para etanol, com densidades nominais de 0,745 e 0,789 kg/L. Para gasolina com etanol, selecione **Mistura**. Os valores são estimativas. A calibração depende do veículo e o cálculo estequiométrico não mede enriquecimento nem corte de combustível em desaceleração. Os totais integram amostras disponíveis e pulam as lacunas. A média usa trechos com velocidade e vazão disponíveis simultaneamente.

Uma viagem requer veículo confirmado e motor ligado. Após desconexão ou parada prolongada do motor, a próxima partida cria outra viagem. Na perda inesperada do processo permanecem os totais da última gravação periódica. O modo demo permite testar os valores e alertas sem gravar viagens. Para usar os lembretes de manutenção, preencha a quilometragem do painel em **Odômetro e manutenção**. Cadastre a quilometragem da próxima troca no formulário de manutenção. A partir dele o app soma a distância que conseguir registrar.

O cartão de temperatura muda em 100 °C e 105 °C. A histerese evita alertas repetidos perto do limite. A tensão usa preferencialmente 0142 e recorre ao ATRV. A versão 0.5.4 consulta periodicamente os modos 03 e 07, com intervalos maiores quando não há resposta válida. A primeira resposta válida do Modo 03 estabelece a referência dos avisos de novos códigos confirmados. O TTS usa a voz pt-BR instalada no Android e pode ser desligado nas configurações.

 O descritor da Car App Library já existe no projeto. A projeção por templates depende de um serviço e de categoria aceita no Android Auto. A tela dividida nativa da central depende do suporte do firmware a multijanela.


## Cores das leituras

Verde significa que a leitura está na faixa de referência do app. Amarelo pede contexto ou observação. Vermelho indica um valor que merece verificação. Cinza indica ausência de leitura recente ou grandeza que depende das condições de uso. O manual de 2010 do Fire Economy 1.0 informa marcha lenta de 800 ± 50 rpm. O painel aplica essa referência com o motor quente e o veículo parado. Para comparar, solte o acelerador e considere cargas como o ar-condicionado. A referência do MAP em lenta é orientativa e depende da altitude. Temperatura, tensão e ajuste de combustível são critérios de triagem. Compare os alertas com o painel e com medições confirmatórias.

[Manual Fiat Família Fire 2010](https://manualzilla.com/doc/6081762/) · [MAP em diferentes regimes](https://www.picoauto.com/library/automotive-guided-tests) · [Guia BLE Vgate](https://forum.vgatemall.com/showthread.php?tid=3826)

## Mostradores, leituras na partida e catálogo da ECU

**Painel do Palio** mostra velocidade, RPM, temperatura e tensão em mostradores. As colunas se ajustam à largura da janela. Verde, amarelo e vermelho indicam as faixas de triagem. O contexto usa as leituras recentes para orientar a comparação: durante a partida, por exemplo, pode sugerir aguardar o motor aquecer ou a tensão estabilizar. O app reconhece partida recente pelo contador 011F, quando a ECU o fornece, ou por uma transição de rotação observada durante a sessão. Abrir ou reconectar com o motor já ligado não basta para confirmar uma partida. A tendência de temperatura usa uma janela curta em memória; as viagens continuam salvas no Room.

**Ver catálogo de PIDs da ECU** aparece na sessão real. A lista segue as páginas de suporte anunciadas no Modo 01. Os sensores que o painel interpreta saem com unidade. Toque em qualquer código listado para acompanhar a resposta bruta da ECU. A lista pode estar vazia se a central não enviar uma página válida. O recurso cobre os PIDs OBD-II anunciados pela central de injeção. Módulos como ABS, airbag, carroceria e parâmetros proprietários Fiat exigem suporte específico do módulo, do protocolo e do aplicativo.

[SAE J1979, leitura desde a partida](https://archive.org/details/gov.law.sae.j1979.2002) · [Dimensões adaptativas no Android](https://developer.android.com/develop/ui/compose/layouts/adaptive)


## APK de teste em paralelo

O APK de teste foi compilado com `-PparallelPackage=true`. O Android o mostra como **Dado Inteligente Dash 0.5.7**, com dados próprios em relação ao pacote original. O APK atualiza a prévia 0.5.6 assinada com o mesmo certificado. A compilação padrão do projeto mantém o identificador principal.

## Versão 0.5.0 · Perfis Fiat e diagnóstico

**Seletor de veículo.** O banco contém Palio Fire 1.0 2010, Strada Working Fire 1.4 2012/13 e Argo Drive Firefly 1.3 2018. A rotina de identificação consulta 0900, seguido de VIN (0902) ou da calibração (0904) conforme o suporte da ECU. O protocolo de ATDPN e as calibrações servem como contexto. O VIN vinculado seleciona o perfil. Sem correspondência, confirme o perfil na folha de seleção. O histórico, os ajustes de combustível e o odômetro usam o veículo selecionado. A migração preserva o histórico anterior sob o Palio, que era o único perfil naquela versão.

**Resumo offline.** O app confirma início depois de 10 segundos acima de 400 rpm. Finaliza ao observar 15 segundos consecutivos com RPM zero ou ao perder a sessão Bluetooth. Em carros com Start&Stop, uma parada automática longa pode separar o percurso em viagens. Viagens acima de dois minutos entram na fila; as mais curtas ficam no histórico. O botão **Coletar resumo do scanner**, na aba **Diagnóstico**, apura uma janela de até dois minutos e solicita os modos 03/07. O freeze frame do modo 02 é tentado quando existe DTC confirmado e a ECU responde. O Bluetooth usa comandos somente de leitura para o diagnóstico. Uma leitura com timeout pode exigir renegociação. O resumo é persistido e o WorkManager aguarda internet. A análise online depende de chave válida, acesso ao modelo e saldo na API.

**Chave e modelo.** Cole sua chave pessoal na aba **Diagnóstico → Configurações da IA → Configurar chave da API**. Em compilação privada ou distribuída a chave não é embutida. O Android Keystore protege a credencial local, e ela segue apenas no cabeçalho HTTPS da Anthropic. Use `anthropic.model=claude-haiku-5-5` em `local.properties` para configurar o valor de BuildConfig do modelo. O envio automático exige ativação explícita na aba Diagnóstico e inclui os resumos pendentes. A chave sozinha permite apenas solicitações individuais. A nova chave não faz o app reenviar diagnósticos já concluídos. O envio contém modelo, tipo de combustível, sintomas escolhidos e estatísticas resumidas, sem VIN ou amostras brutas. Cada chamada reúne regras estáveis e apenas a base do perfil correspondente. O cache efêmero depende do tamanho mínimo e do reaproveitamento no prazo da Anthropic; o app mostra tokens reaproveitados quando a API os informa. A saída usa JSON Schema e é validada antes de ser salva.

**Compilar.** O projeto usa Hilt, Room, WorkManager, Retrofit, OkHttp e Kotlinx Serialization. Rode `./gradlew -PparallelPackage=true :app:testDebugUnitTest :app:assembleDebug :app:lintDebug` para atualizar o aplicativo de teste que foi instalado lado a lado na versão 0.4.0, desde que a assinatura usada seja a mesma. A versão padrão de compilação mantém o identificador original. O módulo funciona na Activity nativa do Android. A projeção de telemetria no Android Auto segue condicionada às categorias aceitas pelo host.

[Anthropic Messages](https://platform.claude.com/docs/en/api/messages/create) · [Cache](https://platform.claude.com/docs/en/build-with-claude/prompt-caching) · [Saída estruturada](https://platform.claude.com/docs/en/build-with-claude/structured-outputs) · [Keystore Android](https://developer.android.com/privacy-and-security/keystore)


## Versão 0.5.1 · CSV e controle de envio

Em **Viagens → Histórico de viagens → Exportar viagens em CSV**, escolha o local pelo seletor do Android. O arquivo contém todo o histórico real do perfil aberto, com datas em UTC, valores em pt-BR, separador ponto e vírgula e colunas de distância, litros estimados, consumo médio e custo. Os snapshots de diagnóstico ficam fora do CSV de viagens.

Na aba **Diagnóstico**, use **Ver resumo local** para conferir os dados e os DTCs disponíveis sem internet. Salvar a chave não liga o envio automático. Use **Enviar este resumo** para uma solicitação individual ou confirme **Enviar resumos automaticamente** para liberar também a fila acumulada. Desligar a opção pausa novos envios automáticos, inclusive trabalhos aguardando conexão. Um pedido que já chegou ao servidor pode terminar.

## Versão 0.5.4 · Saúde do veículo

O Painel, o Scanner, o modo condução e a voz usam o mesmo estado local. Use **Painel → Modo condução** na central Android para manter as leituras principais na tela. A perda de uma leitura aparece como cobertura parcial. Apagar a tela ou ficar sem internet pode ser testado com o serviço do scanner ativo. Permita as notificações do Android e mantenha a voz ativada em **Viagens → Combustível e avisos**.

A fila envia apenas consultas de leitura à ECU. Temperatura, rotação e velocidade têm prioridade, e cada passo do diagnóstico detalhado é intercalado com a telemetria. Os estados de códigos confirmados, pendentes e monitores de emissões dependem das respostas do carro. Os valores de temperatura para avisos são referências de triagem do aplicativo. O histórico da viagem inclui os alertas e, quando disponíveis, as amostras de até dez segundos antes e depois.

Os avisos de tendência só aparecem com três medições recentes acima da referência de pelo menos cinco observações anteriores, com o mesmo combustível configurado, fonte de leitura e temperatura inicial comparável. A tendência da marcha lenta usa amostras quentes com o carro parado. A tendência elétrica usa partidas frias observadas e a mesma fonte de tensão. O Claude usa dados resumidos para relatar achado, confiança e próxima ação com a configuração existente de envio.

### Espelhar do Galaxy para a ESSGOO

1. Ligue o Galaxy e a central à mesma rede Wi-Fi. Conecte o scanner apenas ao Galaxy.
2. No Galaxy, abra **Scanner → Espelho Wi-Fi → Compartilhar neste Galaxy**.
3. Na central, abra **Scanner → Espelho Wi-Fi**, informe o IP e a chave exibidos no Galaxy e toque em **Receber na central**. Abra **Painel → Modo condução** para acompanhar.
4. A chave é temporária e o estado é criptografado na rede local. Redes que isolam os aparelhos podem impedir a comunicação. A voz sai do aparelho conectado ao scanner.

### Verificação no veículo

Use o modo simulador e teste **Simular superaquecimento**, **Simular perda de temperatura** e **Simular código registrado**. Com o Palio parado, confira a comunicação na ESSGOO e no Galaxy, a leitura após a partida, a perda e recuperação do Bluetooth, o serviço com a tela apagada e o repouso do Vgate após desligar a ignição. O modo condução é executado como app nativo da central Android.

## Radares de BH (0.5.8)

Abra **Radares** no Dado Inteligente Dash, ative **Monitoramento por GPS** e autorize a localização precisa. A aba também abre o modo condução usando o velocímetro do aparelho quando a telemetria do veículo está indisponível. O banner mostra o tipo de fiscalização, a distância aproximada e o limite cadastrado nos pontos de velocidade. O aviso falado depende de uma voz offline em português do Brasil instalada no Android. O modo funciona com o app aberto e processa as posições localmente.

A cópia georreferenciada tem os 473 registros do arquivo municipal de 03/11/2026, publicado em 15/11/2026. Fonte e licença de atribuição constam em `app/src/main/assets/radar/bh.json`. As coordenadas foram convertidas de SIRGAS 2000 / UTM 23S (EPSG:31983) para WGS84 (EPSG:4326). O app usa o rumo do GPS e um corredor à frente do veículo. O sentido oficial é exibido quando disponível. A posição por GPS pode confundir vias vizinhas, pistas paralelas e alças. A base embarcada corresponde à competência indicada e pode ser atualizada em novas versões do app.

[Fiscalização Eletrônica · PBH / BHTrans](https://dados.pbh.gov.br/dataset/fiscalizacao-eletronica/resource/e07751db-4ed5-4bb6-9a32-d488e15c4bbf)

## Painel flutuante de radares (0.5.9)

Na central com Android 8 ou superior e GPS, vá em **Radares → Painel flutuante**. Selecione um dos quatro cantos, ative o painel e autorize localização precisa e exibição sobre outros apps. Ao sair do Dado Inteligente Dash, o painel fica sobre o Waze ou outro app. Ele mostra a velocidade por GPS e se expande com o tipo de fiscalização, a distância e o limite, quando cadastrado. O painel deixa os toques passarem para a tela de navegação.

O serviço de localização é iniciado com o Dado Inteligente Dash visível e usa a mesma sessão de GPS dos avisos internos. Encerre na aba Radares ou pela ação **Desligar painel** na notificação, quando visível. A janela não é iniciada automaticamente ao ligar a central.

O filtro cruza o rumo do GPS ou o deslocamento recente com as posições oficiais. Um ponto precisa estar à frente, dentro do corredor estimado e ter ficado mais próximo entre leituras. O algoritmo trabalha por coordenadas, sem mapa de navegação ou identificação de faixa, e pode confundir pistas muito próximas. A cobertura é a mesma base offline de novembro de 2026.

## Correções de radar (0.5.10)

O alerta é retirado quando as leituras recentes mostram que o carro está se afastando, mesmo que o rumo informado pelo GPS ainda indique a direção anterior. Pequenas oscilações compatíveis com a precisão do GPS mantêm o alerta. Quando o Android falha ao iniciar a saída de voz, a aba Radares informa que a voz offline está indisponível.

## Radar via Wi-Fi (0.5.11)

Instale esta versão no Galaxy e na central. Ligue os dois à mesma rede Wi-Fi, por exemplo conectando a central ao hotspot do Galaxy quando o aparelho disponibilizar o endereço local da interface Wi-Fi. No Galaxy, abra **Radares → Radar via Wi-Fi → Usar o GPS do Galaxy → Compartilhar do Galaxy** e permita localização precisa. Na ESSGOO, abra o mesmo menu, informe o IP e a chave mostrados no Galaxy e toque em **Receber na central**. Se quiser ver os alertas sobre o Waze, ative **Painel flutuante** na central depois de iniciar o recebimento.

O Galaxy calcula os alertas e mantém uma sessão de localização do Android para compartilhar mesmo com a tela apagada. O aviso por voz sai no Galaxy. A conexão local usa AES-GCM com uma chave temporária e um desafio por mensagem; o espelho envia apenas velocidade, ID do radar e distância, sem coordenadas. Em caso de perda de comunicação, a central limpa o aviso recebido. Toque em **Parar de receber** para voltar ao GPS local. Se usar o painel flutuante ao trocar a fonte, reative o painel para a nova sessão. O espelho de radar e o espelho OBD podem ser usados simultaneamente e têm chaves independentes.

## Aquisição de localização (0.5.12)

O radar escuta a localização por satélite e, em aparelhos com Android 12 ou superior que disponibilizam o provedor combinado do Android, usa também esse provedor enquanto aguarda um sinal de satélite utilizável. Uma posição recente em cache pode acelerar a primeira leitura. O limite de precisão continua em 35 m. Uma amostra ruim ou antiga é descartada e uma leitura combinada sem velocidade medida não dispara aviso. A central agora distingue perda de comunicação de localização pendente no Galaxy.
